package com.qrevent.server.service;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.db.AttendeeRepository;
import com.qrevent.server.db.DatabaseTransactions;
import com.qrevent.server.db.RegistrationRepository;
import com.qrevent.server.db.RegistrationWriteLock;
import com.qrevent.server.db.SqlErrors;
import com.qrevent.server.image.ImageProcessor;
import com.qrevent.server.image.PaymentProofProcessor;
import com.qrevent.server.security.AttendeeTokenGenerator;
import com.qrevent.server.security.RegistrationRateLimiter;
import com.qrevent.server.validation.RegistrationValidator;
import com.qrevent.server.validation.ValidatedRegistration;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Public registration workflow.
 *
 * <p>Order of operations matches the legacy behavior and Phase 2 design:</p>
 * <ol>
 *   <li>check rate limit</li>
 *   <li>validate fields, companions, and within-request duplicate emails</li>
 *   <li>record the rate-limit attempt</li>
 *   <li>strictly decode Base64 payment proof</li>
 *   <li>validate/convert/store image</li>
 *   <li>serialize writes with the in-process lock and SQLite
 *       {@code BEGIN IMMEDIATE} transaction: active duplicate check, seat
 *       capacity check, insert pending registration, insert leader and
 *       companion attendees with unique tokens, commit</li>
 * </ol>
 *
 * <p>Any failure after the image is stored rolls back and deletes the stored
 * image.</p>
 */
public final class RegistrationService {

    private static final Logger LOGGER = Logger.getLogger(RegistrationService.class.getName());

    private final Path databasePath;
    private final int maxSeats;
    private final RegistrationValidator validator;
    private final PaymentProofProcessor proofProcessor;
    private final ImageProcessor imageProcessor;
    private final RegistrationWriteLock writeLock;
    private final AttendeeTokenGenerator tokenGenerator;
    private final RegistrationRateLimiter rateLimiter;
    private final RegistrationRepository registrationRepository;
    private final AttendeeRepository attendeeRepository;

    public RegistrationService(ServerConfig config,
                               RegistrationValidator validator,
                               PaymentProofProcessor proofProcessor,
                               ImageProcessor imageProcessor,
                               RegistrationWriteLock writeLock,
                               AttendeeTokenGenerator tokenGenerator,
                               RegistrationRateLimiter rateLimiter) {
        this(config, validator, proofProcessor, imageProcessor, writeLock, tokenGenerator, rateLimiter,
                new RegistrationRepository(), new AttendeeRepository());
    }

    RegistrationService(ServerConfig config,
                        RegistrationValidator validator,
                        PaymentProofProcessor proofProcessor,
                        ImageProcessor imageProcessor,
                        RegistrationWriteLock writeLock,
                        AttendeeTokenGenerator tokenGenerator,
                        RegistrationRateLimiter rateLimiter,
                        RegistrationRepository registrationRepository,
                        AttendeeRepository attendeeRepository) {
        Objects.requireNonNull(config, "config");
        this.databasePath = config.getDatabasePath();
        this.maxSeats = config.getMaxSeats();
        this.validator = Objects.requireNonNull(validator, "validator");
        this.proofProcessor = Objects.requireNonNull(proofProcessor, "proofProcessor");
        this.imageProcessor = Objects.requireNonNull(imageProcessor, "imageProcessor");
        this.writeLock = Objects.requireNonNull(writeLock, "writeLock");
        this.tokenGenerator = Objects.requireNonNull(tokenGenerator, "tokenGenerator");
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
        this.registrationRepository = Objects.requireNonNull(registrationRepository, "registrationRepository");
        this.attendeeRepository = Objects.requireNonNull(attendeeRepository, "attendeeRepository");
    }

    public long register(JsonObject payload, String remoteAddress) throws ServiceException {
        if (rateLimiter.isBlocked(remoteAddress)) {
            throw new ServiceException(ResponseCode.RATE_LIMITED,
                    "Too many registration attempts. Please try again later");
        }

        ValidatedRegistration registration = validator.validate(payload);
        rateLimiter.recordAttempt(remoteAddress);

        byte[] rawImage = proofProcessor.decode(registration.paymentProofBase64());
        String storedFilename = imageProcessor.processAndStore(rawImage);
        try {
            return persist(registration, storedFilename);
        } catch (ServiceException e) {
            imageProcessor.deleteStored(storedFilename);
            throw e;
        } catch (RuntimeException | Error e) {
            imageProcessor.deleteStored(storedFilename);
            throw e;
        }
    }

    private long persist(ValidatedRegistration registration, String storedFilename) throws ServiceException {
        List<ValidatedRegistration.Person> people = registration.allPeople();
        List<String> emails = registration.allEmails();

        writeLock.lock();
        try {
            return DatabaseTransactions.executeImmediate(databasePath, connection -> {
                String activeEmail = attendeeRepository.findFirstActiveEmail(connection, emails);
                if (activeEmail != null) {
                    // Never reveal which email address is already registered.
                    throw new ServiceRollback(new ServiceException(ResponseCode.CONFLICT,
                            "One of the email addresses is already registered"));
                }

                int occupiedSeats = attendeeRepository.countOccupiedSeats(connection);
                if ((long) occupiedSeats + people.size() > maxSeats) {
                    throw new ServiceRollback(new ServiceException(ResponseCode.CAPACITY_FULL,
                            "The event is full"));
                }

                long registrationId = registrationRepository.insertPending(connection,
                        registration.name(), registration.phone(), registration.email(), storedFilename);

                Set<String> usedTokens = new HashSet<>();
                for (ValidatedRegistration.Person person : people) {
                    String token = generateUniqueToken(connection, usedTokens);
                    attendeeRepository.insert(connection, registrationId,
                            person.name(), person.email(), person.leader(), token);
                }
                return registrationId;
            });
        } catch (ServiceRollback rollback) {
            throw rollback.failure;
        } catch (SQLException e) {
            if (SqlErrors.isBusyOrLocked(e)) {
                throw new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
            }
            LOGGER.log(Level.SEVERE, "Registration transaction failed: " + e.getClass().getSimpleName());
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Registration could not be completed");
        } finally {
            writeLock.unlock();
        }
    }

    private String generateUniqueToken(Connection connection, Set<String> usedTokens) throws SQLException {
        for (int attempt = 0; attempt < 8; attempt++) {
            String token = tokenGenerator.generate();
            if (token == null || token.isBlank() || !usedTokens.add(token)) {
                continue;
            }
            if (attendeeRepository.tokenExists(connection, token)) {
                usedTokens.remove(token);
                continue;
            }
            return token;
        }
        throw new SQLException("Unable to generate a unique attendee token");
    }

    /**
     * Unchecked wrapper used to roll back the immediate transaction while
     * preserving a safe {@link ServiceException}.
     */
    private static final class ServiceRollback extends RuntimeException {
        private final ServiceException failure;

        private ServiceRollback(ServiceException failure) {
            super(failure.getMessage(), null, false, false);
            this.failure = failure;
        }
    }
}
