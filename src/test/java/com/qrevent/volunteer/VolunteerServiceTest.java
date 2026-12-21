package com.qrevent.volunteer;

import com.google.gson.JsonObject;
import com.qrevent.TestSupport;
import com.qrevent.db.Database;
import com.qrevent.db.Repositories;
import com.qrevent.protocol.Command;
import com.qrevent.protocol.Message;
import com.qrevent.protocol.ResponseCode;
import com.qrevent.tickets.EmailSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolunteerServiceTest {

    @TempDir
    Path dir;

    private record Env(TestSupport.Services services, String adminToken,
                       String volunteerSession, String volunteerLink, long attendeeId,
                       String attendeeToken, long registrationId) {
    }

    private Env setup(boolean acceptRegistration) throws Exception {
        TestSupport.Services services = TestSupport.services(TestSupport.initializedConfig(dir),
                new EmailSender.Disabled());
        long registrationId = services.registration().register(
                TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com"),
                "203.0.113.5");

        String adminToken = TestSupport.adminLogin(services.router());
        if (acceptRegistration) {
            JsonObject decision = new JsonObject();
            decision.addProperty("registrationId", registrationId);
            decision.addProperty("action", "accept");
            TestSupport.call(services.router(), Command.ADMIN_DECIDE, decision, adminToken);
        }

        JsonObject add = new JsonObject();
        add.addProperty("name", "Volunteer One");
        Message.Response added = TestSupport.call(services.router(), Command.ADMIN_ADD_VOLUNTEER,
                add, adminToken);
        String volunteerLink = added.payload().get("token").getAsString();

        JsonObject login = new JsonObject();
        login.addProperty("token", volunteerLink);
        Message.Response session = TestSupport.call(services.router(), Command.VOLUNTEER_LOGIN,
                login, null);
        String volunteerSession = session.payload().get("sessionToken").getAsString();

        try (Connection connection = Database.openExisting(services.config().database)) {
            Repositories.AttendeeRow attendee =
                    Repositories.Attendees.findByRegistration(connection, registrationId).get(0);
            return new Env(services, adminToken, volunteerSession, volunteerLink,
                    attendee.id(), attendee.token(), registrationId);
        }
    }

    @Test
    void volunteerChecksInATicketOnlyOnce() throws Exception {
        Env env = setup(true);

        Message.Response ping = TestSupport.call(env.services().router(), Command.VOLUNTEER_PING,
                new JsonObject(), env.volunteerSession());
        assertTrue(ping.success());
        assertEquals("Volunteer One", ping.payload().get("volunteer").getAsString());

        JsonObject scan = new JsonObject();
        scan.addProperty("qrContent", "QREVENT:TICKET:" + env.attendeeToken());
        Message.Response first = TestSupport.call(env.services().router(),
                Command.VOLUNTEER_CHECK_TICKET, scan, env.volunteerSession());
        assertTrue(first.success());
        assertTrue(first.payload().get("checkedIn").getAsBoolean());

        Message.Response second = TestSupport.call(env.services().router(),
                Command.VOLUNTEER_CHECK_TICKET, scan, env.volunteerSession());
        assertEquals(ResponseCode.CONFLICT, second.code());
    }

    @Test
    void manualCheckInAndLookupWork() throws Exception {
        Env env = setup(true);

        JsonObject lookup = new JsonObject();
        lookup.addProperty("query", "Ahmed");
        Message.Response found = TestSupport.call(env.services().router(),
                Command.VOLUNTEER_LOOKUP, lookup, env.volunteerSession());
        assertTrue(found.success());
        assertEquals(1, found.payload().getAsJsonArray("results").size());

        JsonObject check = new JsonObject();
        check.addProperty("attendeeId", env.attendeeId());
        Message.Response checked = TestSupport.call(env.services().router(),
                Command.VOLUNTEER_CHECK_ATTENDEE, check, env.volunteerSession());
        assertTrue(checked.success());

        Message.Response again = TestSupport.call(env.services().router(),
                Command.VOLUNTEER_CHECK_ATTENDEE, check, env.volunteerSession());
        assertEquals(ResponseCode.CONFLICT, again.code());
    }

    @Test
    void pendingRegistrationCannotCheckIn() throws Exception {
        Env env = setup(false);

        JsonObject scan = new JsonObject();
        scan.addProperty("qrContent", "QREVENT:TICKET:" + env.attendeeToken());
        Message.Response response = TestSupport.call(env.services().router(),
                Command.VOLUNTEER_CHECK_TICKET, scan, env.volunteerSession());

        assertEquals(ResponseCode.CONFLICT, response.code());
    }

    @Test
    void inactiveOrUnknownVolunteerCannotSignIn() throws Exception {
        Env env = setup(true);
        JsonObject login = new JsonObject();
        login.addProperty("token", "unknown-token");
        assertEquals(ResponseCode.UNAUTHORIZED,
                TestSupport.call(env.services().router(), Command.VOLUNTEER_LOGIN, login, null).code());

        // Admin session is not a volunteer session.
        assertEquals(ResponseCode.FORBIDDEN,
                TestSupport.call(env.services().router(), Command.VOLUNTEER_PING,
                        new JsonObject(), env.adminToken()).code());
    }
}
