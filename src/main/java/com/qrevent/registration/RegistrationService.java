package com.qrevent.registration;

import com.google.gson.JsonObject;
import com.qrevent.Config;
import com.qrevent.RateLimiter;
import com.qrevent.ServiceException;
import com.qrevent.db.Repositories;
import com.qrevent.db.Transactions;
import com.qrevent.protocol.ResponseCode;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Public registration: rate limit, validate, store the proof, then persist the
 * registration and its attendees in one immediate transaction.
 */
public final class RegistrationService {

    private static final Logger LOGGER = Logger.getLogger(RegistrationService.class.getName());

    private final Config config;
    private final RegistrationValidator validator;
    private final ImageStore images;
    private final RateLimiter limiter;
    private final SecureRandom random = new SecureRandom();

    public RegistrationService(Config config, RegistrationValidator validator,
                               ImageStore images, RateLimiter limiter) {
        this.config = config;
        this.validator = validator;
        this.images = images;
        this.limiter = limiter;
    }

    public long register(JsonObject payload, String remoteAddress) throws ServiceException {
        if (limiter.isBlocked(remoteAddress)) {
            throw new ServiceException(ResponseCode.RATE_LIMITED,
                    "Too many registration attempts. Please try again later");
        }
        RegistrationValidator.Validated registration = validator.validate(payload);
        limiter.record(remoteAddress);

        String stored = images.store(registration.paymentProofBase64());
        try {
            return persist(registration, stored);
        } catch (ServiceException | RuntimeException | Error e) {
            images.delete(stored);
            throw e;
        }
    }

    private long persist(RegistrationValidator.Validated registration, String stored)
            throws ServiceException {
        List<RegistrationValidator.Person> people = registration.people();
        List<String> emails = registration.emails();
        try {
            return Transactions.immediate(config.database, connection -> {
                String activeEmail = Repositories.Attendees.firstActiveEmail(connection, emails);
                if (activeEmail != null) {
                    // Never reveal which address is already registered.
                    throw new Transactions.Abort(new ServiceException(ResponseCode.CONFLICT,
                            "One of the email addresses is already registered"));
                }
                int occupied = Repositories.Attendees.countOccupiedSeats(connection);
                if ((long) occupied + people.size() > config.maxSeats) {
                    throw new Transactions.Abort(new ServiceException(ResponseCode.CAPACITY_FULL,
                            "The event is full"));
                }
                long registrationId = Repositories.Registrations.insertPending(connection,
                        registration.name(), registration.phone(), registration.email(), stored);
                Set<String> used = new HashSet<>();
                for (RegistrationValidator.Person person : people) {
                    Repositories.Attendees.insert(connection, registrationId, person.name(),
                            person.email(), person.leader(), uniqueToken(connection, used));
                }
                return registrationId;
            });
        } catch (SQLException e) {
            if (Transactions.isBusy(e)) {
                throw new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
            }
            LOGGER.log(Level.SEVERE, "Registration transaction failed: " + e.getClass().getSimpleName());
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Registration could not be completed");
        }
    }

    private String uniqueToken(Connection connection, Set<String> used) throws SQLException {
        for (int attempt = 0; attempt < 8; attempt++) {
            byte[] bytes = new byte[16];
            random.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            if (used.add(token) && !Repositories.Attendees.tokenExists(connection, token)) {
                return token;
            }
            used.remove(token);
        }
        throw new SQLException("Unable to generate a unique attendee token");
    }
}
