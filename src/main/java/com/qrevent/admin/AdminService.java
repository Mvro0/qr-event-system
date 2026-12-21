package com.qrevent.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.qrevent.Auth;
import com.qrevent.Config;
import com.qrevent.RateLimiter;
import com.qrevent.ServiceException;
import com.qrevent.db.Database;
import com.qrevent.db.Repositories;
import com.qrevent.db.Transactions;
import com.qrevent.protocol.Payload;
import com.qrevent.protocol.ResponseCode;
import com.qrevent.registration.ImageStore;
import com.qrevent.tickets.EmailSender;
import com.qrevent.tickets.QrTickets;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Administrator operations: sign-in, registration review, ticket delivery,
 * and volunteer management.
 */
public final class AdminService {

    private static final Logger LOGGER = Logger.getLogger(AdminService.class.getName());
    private static final int LIST_LIMIT = 200;
    private static final Set<String> STATUSES = Set.of("pending", "accepted", "rejected");

    private final Config config;
    private final Auth.Sessions sessions;
    private final RateLimiter loginLimiter;
    private final ImageStore images;
    private final EmailSender email;
    private final String verificationHash;
    private final SecureRandom random = new SecureRandom();

    public AdminService(Config config, Auth.Sessions sessions, RateLimiter loginLimiter,
                        ImageStore images, EmailSender email) {
        this.config = config;
        this.sessions = sessions;
        this.loginLimiter = loginLimiter;
        this.images = images;
        this.email = email;
        this.verificationHash = config.adminPasswordHash.isEmpty()
                ? Auth.PasswordHasher.hash("unconfigured-admin".toCharArray())
                : config.adminPasswordHash;
    }

    // ---------- authentication ----------

    public JsonObject login(JsonObject payload, String remoteAddress) throws ServiceException {
        if (loginLimiter.isBlocked(remoteAddress)) {
            throw new ServiceException(ResponseCode.RATE_LIMITED,
                    "Too many sign-in attempts. Please try again later");
        }
        String username = Payload.string(payload, "username", 100);
        String password = Payload.string(payload, "password", 256);

        boolean usernameOk = MessageDigest.isEqual(username.getBytes(StandardCharsets.UTF_8),
                config.adminUsername.getBytes(StandardCharsets.UTF_8));
        boolean passwordOk = Auth.PasswordHasher.verify(password.toCharArray(), verificationHash);

        if (!usernameOk || !passwordOk || config.adminUsername.isEmpty()
                || config.adminPasswordHash.isEmpty()) {
            loginLimiter.record(remoteAddress);
            throw new ServiceException(ResponseCode.UNAUTHORIZED, "Invalid username or password");
        }
        String token = sessions.create(Auth.Role.ADMIN, 0, config.adminUsername);
        JsonObject response = new JsonObject();
        response.addProperty("sessionToken", token);
        response.addProperty("role", "ADMIN");
        response.addProperty("username", config.adminUsername);
        response.addProperty("expiresAt", Instant.now()
                .plusSeconds(config.sessionTtlSeconds).toString());
        return response;
    }

    public JsonObject logout(String sessionToken) throws ServiceException {
        if (sessionToken == null || sessionToken.isBlank()) {
            throw new ServiceException(ResponseCode.UNAUTHORIZED, "Authentication required");
        }
        sessions.invalidate(sessionToken);
        JsonObject response = new JsonObject();
        response.addProperty("loggedOut", true);
        return response;
    }

    // ---------- registrations ----------

    public JsonObject listRegistrations(JsonObject payload) throws ServiceException {
        String status = Payload.optionalString(payload, "status", "pending", 20);
        if (!STATUSES.contains(status)) {
            throw Payload.invalid("status must be pending, accepted, or rejected");
        }
        String query = Payload.optionalString(payload, "query", "", 100);

        try (Connection connection = Database.openExisting(config.database)) {
            List<Repositories.RegistrationRow> rows =
                    Repositories.Registrations.findForAdmin(connection, status, query, LIST_LIMIT);
            List<Long> ids = new ArrayList<>(rows.size());
            for (Repositories.RegistrationRow row : rows) {
                ids.add(row.id());
            }
            Map<Long, List<Repositories.AttendeeRow>> attendees = new HashMap<>();
            for (Repositories.AttendeeRow attendee
                    : Repositories.Attendees.findByRegistrationIds(connection, ids)) {
                attendees.computeIfAbsent(attendee.registrationId(), key -> new ArrayList<>())
                        .add(attendee);
            }
            Map<String, Integer> counts = Repositories.Registrations.countByStatus(connection);

            JsonArray rowArray = new JsonArray();
            for (Repositories.RegistrationRow row : rows) {
                JsonObject item = new JsonObject();
                item.addProperty("id", row.id());
                item.addProperty("name", row.name());
                item.addProperty("phone", row.phone());
                item.addProperty("email", row.email());
                item.addProperty("status", row.status());
                item.addProperty("note", row.note());
                item.addProperty("createdAt", row.createdAt());
                item.addProperty("decidedAt", row.decidedAt());
                item.addProperty("paymentProofAvailable", row.paymentFile() != null);
                JsonArray attendeeArray = new JsonArray();
                for (Repositories.AttendeeRow attendee : attendees.getOrDefault(row.id(), List.of())) {
                    attendeeArray.add(attendeeJson(attendee));
                }
                item.add("attendees", attendeeArray);
                rowArray.add(item);
            }

            JsonObject countObject = new JsonObject();
            countObject.addProperty("pending", counts.getOrDefault("pending", 0));
            countObject.addProperty("accepted", counts.getOrDefault("accepted", 0));
            countObject.addProperty("rejected", counts.getOrDefault("rejected", 0));

            JsonObject response = new JsonObject();
            response.add("rows", rowArray);
            response.add("counts", countObject);
            response.addProperty("price", config.ticketPrice);
            return response;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to load registrations");
        }
    }

    public JsonObject paymentProof(JsonObject payload) throws ServiceException {
        long id = Payload.positiveLong(payload, "registrationId");
        final String stored;
        try (Connection connection = Database.openExisting(config.database)) {
            stored = Repositories.Registrations.findPaymentFile(connection, id);
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to load payment proof");
        }
        if (stored == null) {
            throw new ServiceException(ResponseCode.NOT_FOUND, "Registration not found");
        }
        byte[] bytes = images.read(stored);
        JsonObject response = new JsonObject();
        response.addProperty("registrationId", id);
        response.addProperty("mimeType", "image/jpeg");
        response.addProperty("data", Base64.getEncoder().encodeToString(bytes));
        return response;
    }

    public JsonObject decide(JsonObject payload) throws ServiceException {
        long id = Payload.positiveLong(payload, "registrationId");
        String action = Payload.string(payload, "action", 20);
        String status = switch (action) {
            case "accept" -> "accepted";
            case "reject" -> "rejected";
            default -> throw Payload.invalid("action must be accept or reject");
        };
        String note = Payload.optionalString(payload, "note", "", 300);

        try {
            Transactions.immediate(config.database, connection -> {
                if (Repositories.Registrations.findStatus(connection, id) == null) {
                    throw new Transactions.Abort(
                            new ServiceException(ResponseCode.NOT_FOUND, "Registration not found"));
                }
                if (!Repositories.Registrations.updateDecision(connection, id, status, note)) {
                    throw new Transactions.Abort(
                            new ServiceException(ResponseCode.NOT_FOUND, "Registration not found"));
                }
                return status;
            });
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to save the decision");
        }

        if ("accepted".equals(status)) {
            sendTickets(id);
        }
        JsonObject response = new JsonObject();
        response.addProperty("registrationId", id);
        response.addProperty("status", status);
        return response;
    }

    // ---------- tickets ----------

    public JsonObject ticketQr(JsonObject payload) throws ServiceException {
        long attendeeId = Payload.positiveLong(payload, "attendeeId");
        Repositories.AttendeeInfo info = attendee(attendeeId);
        byte[] png = QrTickets.ticketPng(config.eventName, info.name(), info.token());
        JsonObject response = new JsonObject();
        response.addProperty("attendeeId", attendeeId);
        response.addProperty("mimeType", "image/png");
        response.addProperty("data", Base64.getEncoder().encodeToString(png));
        return response;
    }

    public JsonObject resendTicket(JsonObject payload) throws ServiceException {
        long attendeeId = Payload.positiveLong(payload, "attendeeId");
        Repositories.AttendeeInfo info = attendee(attendeeId);
        if (!"accepted".equals(info.registrationStatus())) {
            throw new ServiceException(ResponseCode.CONFLICT, "Registration is not accepted");
        }
        boolean sent = sendTicket(info.name(), info.email(), info.token());
        JsonObject response = new JsonObject();
        response.addProperty("attendeeId", attendeeId);
        response.addProperty("sent", sent);
        return response;
    }

    private void sendTickets(long registrationId) {
        try (Connection connection = Database.openExisting(config.database)) {
            for (Repositories.AttendeeRow attendee
                    : Repositories.Attendees.findByRegistration(connection, registrationId)) {
                if (sendTicket(attendee.name(), attendee.email(), attendee.token())) {
                    Repositories.Attendees.markEmailSent(connection, attendee.id());
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.WARNING, "Ticket delivery failed: " + e.getClass().getSimpleName());
        }
    }

    private boolean sendTicket(String name, String emailAddress, String token) {
        try {
            byte[] png = QrTickets.ticketPng(config.eventName, name, token);
            email.sendTicket(emailAddress, name, png);
            return true;
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Ticket email failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private Repositories.AttendeeInfo attendee(long attendeeId) throws ServiceException {
        try (Connection connection = Database.openExisting(config.database)) {
            Repositories.AttendeeInfo info = Repositories.Attendees.findById(connection, attendeeId);
            if (info == null) {
                throw new ServiceException(ResponseCode.NOT_FOUND, "Attendee not found");
            }
            return info;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to load the attendee");
        }
    }

    // ---------- volunteers ----------

    public JsonObject listVolunteers() throws ServiceException {
        try (Connection connection = Database.openExisting(config.database)) {
            JsonArray array = new JsonArray();
            for (Repositories.VolunteerRow volunteer : Repositories.Volunteers.list(connection)) {
                JsonObject item = new JsonObject();
                item.addProperty("id", volunteer.id());
                item.addProperty("name", volunteer.name());
                item.addProperty("token", volunteer.token());
                item.addProperty("active", volunteer.active());
                item.addProperty("lastSeen", volunteer.lastSeen());
                item.addProperty("createdAt", volunteer.createdAt());
                array.add(item);
            }
            JsonObject response = new JsonObject();
            response.add("volunteers", array);
            return response;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to load volunteers");
        }
    }

    public JsonObject addVolunteer(JsonObject payload) throws ServiceException {
        String name = Payload.string(payload, "name", 100).trim();
        if (name.length() < 2) {
            throw Payload.invalid("Volunteer name is too short");
        }
        String token = randomToken();
        try (Connection connection = Database.openExisting(config.database)) {
            long id = Repositories.Volunteers.insert(connection, name, token);
            JsonObject response = new JsonObject();
            response.addProperty("id", id);
            response.addProperty("name", name);
            response.addProperty("token", token);
            response.addProperty("active", true);
            return response;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to add the volunteer");
        }
    }

    public JsonObject toggleVolunteer(JsonObject payload) throws ServiceException {
        long id = Payload.positiveLong(payload, "volunteerId");
        boolean active = Payload.bool(payload, "active");
        try (Connection connection = Database.openExisting(config.database)) {
            if (!Repositories.Volunteers.setActive(connection, id, active)) {
                throw new ServiceException(ResponseCode.NOT_FOUND, "Volunteer not found");
            }
            JsonObject response = new JsonObject();
            response.addProperty("volunteerId", id);
            response.addProperty("active", active);
            return response;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to update the volunteer");
        }
    }

    // ---------- helpers ----------

    private String randomToken() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static JsonObject attendeeJson(Repositories.AttendeeRow attendee) {
        JsonObject json = new JsonObject();
        json.addProperty("id", attendee.id());
        json.addProperty("name", attendee.name());
        json.addProperty("email", attendee.email());
        json.addProperty("leader", attendee.leader());
        json.addProperty("emailSent", attendee.emailSent());
        json.addProperty("used", attendee.used());
        json.addProperty("usedAt", attendee.usedAt());
        return json;
    }

    private static ServiceException sqlFailure(SQLException e, String safeMessage) {
        if (Transactions.isBusy(e)) {
            return new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
        }
        LOGGER.log(Level.SEVERE, "Database operation failed: " + e.getClass().getSimpleName());
        return new ServiceException(ResponseCode.INTERNAL_ERROR, safeMessage);
    }
}
