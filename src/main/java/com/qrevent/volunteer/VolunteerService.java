package com.qrevent.volunteer;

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
import com.qrevent.tickets.QrTickets;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Volunteer sign-in and event check-in.
 *
 * <p>Check-in is a single conditional UPDATE ({@code used = 0}): the second
 * scan of the same ticket always fails with CONFLICT, even under concurrent
 * requests.</p>
 */
public final class VolunteerService {

    private static final Logger LOGGER = Logger.getLogger(VolunteerService.class.getName());

    private final Config config;
    private final Auth.Sessions sessions;
    private final RateLimiter loginLimiter;

    public VolunteerService(Config config, Auth.Sessions sessions, RateLimiter loginLimiter) {
        this.config = config;
        this.sessions = sessions;
        this.loginLimiter = loginLimiter;
    }

    public JsonObject login(JsonObject payload, String remoteAddress) throws ServiceException {
        if (loginLimiter.isBlocked(remoteAddress)) {
            throw new ServiceException(ResponseCode.RATE_LIMITED,
                    "Too many sign-in attempts. Please try again later");
        }
        String token = Payload.string(payload, "token", 200);
        try (Connection connection = Database.openExisting(config.database)) {
            Repositories.VolunteerRow volunteer = Repositories.Volunteers.findByToken(connection, token);
            if (volunteer == null || !volunteer.active()) {
                loginLimiter.record(remoteAddress);
                throw new ServiceException(ResponseCode.UNAUTHORIZED, "Invalid or inactive volunteer link");
            }
            Repositories.Volunteers.touch(connection, volunteer.id());
            String sessionToken = sessions.create(Auth.Role.VOLUNTEER, volunteer.id(), volunteer.name());
            JsonObject response = new JsonObject();
            response.addProperty("sessionToken", sessionToken);
            response.addProperty("role", "VOLUNTEER");
            response.addProperty("name", volunteer.name());
            response.addProperty("expiresAt", Instant.now()
                    .plusSeconds(config.sessionTtlSeconds).toString());
            return response;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to sign in");
        }
    }

    public JsonObject ping(Auth.Session session) throws ServiceException {
        try (Connection connection = Database.openExisting(config.database)) {
            Repositories.Volunteers.touch(connection, session.subjectId());
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to update volunteer status");
        }
        JsonObject response = new JsonObject();
        response.addProperty("pong", true);
        response.addProperty("volunteer", session.name());
        return response;
    }

    /**
     * Checks a scanned QR payload (or a raw attendee token).
     */
    public JsonObject checkTicket(JsonObject payload, Auth.Session session) throws ServiceException {
        String content = Payload.string(payload, "qrContent", 500);
        String token = content.startsWith(QrTickets.PREFIX)
                ? QrTickets.parse(content)
                : content.trim();
        return check(token, session);
    }

    /**
     * Manual check-in by attendee id.
     */
    public JsonObject checkAttendee(JsonObject payload, Auth.Session session) throws ServiceException {
        long attendeeId = Payload.positiveLong(payload, "attendeeId");
        try (Connection connection = Database.openExisting(config.database)) {
            Repositories.AttendeeInfo info = Repositories.Attendees.findById(connection, attendeeId);
            if (info == null) {
                throw new ServiceException(ResponseCode.NOT_FOUND, "Attendee not found");
            }
            return checkIn(connection, info, session);
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to check in");
        }
    }

    private JsonObject check(String token, Auth.Session session) throws ServiceException {
        try (Connection connection = Database.openExisting(config.database)) {
            Repositories.AttendeeInfo info = Repositories.Attendees.findByToken(connection, token);
            if (info == null) {
                throw new ServiceException(ResponseCode.NOT_FOUND, "Ticket not found");
            }
            return checkIn(connection, info, session);
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to check in");
        }
    }

    private JsonObject checkIn(Connection connection, Repositories.AttendeeInfo info,
                              Auth.Session session) throws SQLException, ServiceException {
        if (!"accepted".equals(info.registrationStatus())) {
            throw new ServiceException(ResponseCode.CONFLICT, "Registration is not accepted");
        }
        if (info.used()) {
            throw new ServiceException(ResponseCode.CONFLICT, "Ticket already used");
        }
        if (!Repositories.Attendees.markUsed(connection, info.id(), session.subjectId())) {
            throw new ServiceException(ResponseCode.CONFLICT, "Ticket already used");
        }
        JsonObject response = new JsonObject();
        response.addProperty("checkedIn", true);
        response.addProperty("attendeeId", info.id());
        response.addProperty("name", info.name());
        response.addProperty("email", info.email());
        response.addProperty("registrationName", info.registrationName());
        response.addProperty("leader", info.leader());
        return response;
    }

    public JsonObject lookup(JsonObject payload) throws ServiceException {
        String query = Payload.string(payload, "query", 100).trim();
        try (Connection connection = Database.openExisting(config.database)) {
            JsonArray array = new JsonArray();
            for (Repositories.AttendeeInfo info : Repositories.Attendees.search(connection, query, 50)) {
                JsonObject item = new JsonObject();
                item.addProperty("attendeeId", info.id());
                item.addProperty("registrationId", info.registrationId());
                item.addProperty("name", info.name());
                item.addProperty("email", info.email());
                item.addProperty("phone", info.phone());
                item.addProperty("leader", info.leader());
                item.addProperty("used", info.used());
                item.addProperty("usedAt", info.usedAt());
                array.add(item);
            }
            JsonObject response = new JsonObject();
            response.add("results", array);
            return response;
        } catch (SQLException e) {
            throw sqlFailure(e, "Unable to search attendees");
        }
    }

    private static ServiceException sqlFailure(SQLException e, String safeMessage) {
        if (Transactions.isBusy(e)) {
            return new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
        }
        LOGGER.log(Level.SEVERE, "Volunteer database operation failed: " + e.getClass().getSimpleName());
        return new ServiceException(ResponseCode.INTERNAL_ERROR, safeMessage);
    }
}
