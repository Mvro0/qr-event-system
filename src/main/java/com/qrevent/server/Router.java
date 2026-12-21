package com.qrevent.server;

import com.google.gson.JsonObject;
import com.qrevent.Auth;
import com.qrevent.Config;
import com.qrevent.ServiceException;
import com.qrevent.admin.AdminService;
import com.qrevent.db.Database;
import com.qrevent.db.Repositories;
import com.qrevent.db.Transactions;
import com.qrevent.protocol.Message;
import com.qrevent.protocol.ResponseCode;
import com.qrevent.registration.RegistrationService;
import com.qrevent.volunteer.VolunteerService;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Dispatches one parsed request to the right service and always returns a
 * protocol response.
 */
public final class Router {

    private static final Logger LOGGER = Logger.getLogger(Router.class.getName());

    private final Config config;
    private final RegistrationService registration;
    private final AdminService admin;
    private final VolunteerService volunteer;
    private final Auth.Sessions sessions;

    public Router(Config config,
                  RegistrationService registration,
                  AdminService admin,
                  VolunteerService volunteer,
                  Auth.Sessions sessions) {
        this.config = config;
        this.registration = registration;
        this.admin = admin;
        this.volunteer = volunteer;
        this.sessions = sessions;
    }

    public Message.Response route(Message.Request request, String remoteAddress) {
        String requestId = request.requestId();
        if (request.command() == null) {
            return Message.Response.error(requestId, ResponseCode.UNKNOWN_COMMAND,
                    "Unknown or unsupported command");
        }
        try {
            JsonObject payload = request.payload() == null ? new JsonObject() : request.payload();
            switch (request.command()) {
                case PING:
                    return ok(requestId, pong());

                case GET_PUBLIC_CONFIG:
                    return ok(requestId, publicConfig());

                case REGISTER: {
                    long id = registration.register(payload, remoteAddress);
                    JsonObject result = new JsonObject();
                    result.addProperty("registrationId", id);
                    result.addProperty("status", "pending");
                    return ok(requestId, result);
                }

                case ADMIN_LOGIN:
                    return ok(requestId, admin.login(payload, remoteAddress));

                case VOLUNTEER_LOGIN:
                    return ok(requestId, volunteer.login(payload, remoteAddress));

                case LOGOUT:
                    return ok(requestId, admin.logout(request.sessionToken()));

                case ADMIN_LIST_REGISTRATIONS:
                    adminSession(request);
                    return ok(requestId, admin.listRegistrations(payload));

                case ADMIN_GET_PAYMENT_PROOF:
                    adminSession(request);
                    return ok(requestId, admin.paymentProof(payload));

                case ADMIN_DECIDE:
                    adminSession(request);
                    return ok(requestId, admin.decide(payload));

                case ADMIN_GET_TICKET_QR:
                    adminSession(request);
                    return ok(requestId, admin.ticketQr(payload));

                case ADMIN_RESEND_TICKET:
                    adminSession(request);
                    return ok(requestId, admin.resendTicket(payload));

                case ADMIN_LIST_VOLUNTEERS:
                    adminSession(request);
                    return ok(requestId, admin.listVolunteers());

                case ADMIN_ADD_VOLUNTEER:
                    adminSession(request);
                    return ok(requestId, admin.addVolunteer(payload));

                case ADMIN_TOGGLE_VOLUNTEER:
                    adminSession(request);
                    return ok(requestId, admin.toggleVolunteer(payload));

                case VOLUNTEER_PING: {
                    Auth.Session session = volunteerSession(request);
                    return ok(requestId, volunteer.ping(session));
                }

                case VOLUNTEER_CHECK_TICKET: {
                    Auth.Session session = volunteerSession(request);
                    return ok(requestId, volunteer.checkTicket(payload, session));
                }

                case VOLUNTEER_CHECK_ATTENDEE: {
                    Auth.Session session = volunteerSession(request);
                    return ok(requestId, volunteer.checkAttendee(payload, session));
                }

                case VOLUNTEER_LOOKUP:
                    volunteerSession(request);
                    return ok(requestId, volunteer.lookup(payload));

                default:
                    return Message.Response.error(requestId, ResponseCode.UNKNOWN_COMMAND,
                            "Unknown or unsupported command");
            }
        } catch (ServiceException e) {
            return Message.Response.error(requestId, e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Unhandled error for command "
                    + request.command() + ": " + e.getClass().getSimpleName());
            return Message.Response.error(requestId, ResponseCode.INTERNAL_ERROR, "Internal server error");
        }
    }

    private Auth.Session adminSession(Message.Request request) throws ServiceException {
        return sessions.require(request.sessionToken(), Auth.Role.ADMIN);
    }

    private Auth.Session volunteerSession(Message.Request request) throws ServiceException {
        return sessions.require(request.sessionToken(), Auth.Role.VOLUNTEER);
    }

    private static JsonObject pong() {
        JsonObject payload = new JsonObject();
        payload.addProperty("pong", true);
        return payload;
    }

    /**
     * Event settings and remaining seats, with database settings overriding
     * configured payment values.
     */
    private JsonObject publicConfig() throws ServiceException {
        try (Connection connection = Database.openExisting(config.database)) {
            Map<String, String> settings = Repositories.Settings.findAll(connection);
            int remaining = Math.max(0, config.maxSeats - Repositories.Attendees.countOccupiedSeats(connection));

            JsonObject payload = new JsonObject();
            payload.addProperty("eventName", config.eventName);
            payload.addProperty("paymentNote",
                    settings.getOrDefault("payment_note", config.paymentNote));
            payload.addProperty("vodafoneCash",
                    settings.getOrDefault("vodafone_cash", config.vodafoneCash));
            payload.addProperty("instapay",
                    settings.getOrDefault("instapay", config.instapay));
            payload.addProperty("price", config.ticketPrice);
            payload.addProperty("closed", remaining <= 0);
            String badgeMode = settings.getOrDefault("badge_mode", "hidden");
            if ("real".equals(badgeMode)) {
                payload.addProperty("badge", remaining);
            } else if ("custom".equals(badgeMode)) {
                payload.addProperty("badge", parseInt(settings.get("badge_number")));
            } else {
                payload.add("badge", com.google.gson.JsonNull.INSTANCE);
            }
            payload.addProperty("maxCompanions", config.maxCompanions);
            return payload;
        } catch (SQLException e) {
            if (Transactions.isBusy(e)) {
                throw new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
            }
            LOGGER.log(Level.SEVERE, "Failed to load public config: " + e.getClass().getSimpleName());
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Unable to load event configuration");
        }
    }

    private static int parseInt(String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Message.Response ok(String requestId, JsonObject payload) {
        return Message.Response.ok(requestId, payload);
    }
}
