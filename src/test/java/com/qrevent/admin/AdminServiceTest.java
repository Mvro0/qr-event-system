package com.qrevent.admin;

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
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminServiceTest {

    @TempDir
    Path dir;

    private static final class RecordingEmail implements EmailSender {
        final List<String> recipients = new ArrayList<>();

        @Override
        public void sendTicket(String to, String attendeeName, byte[] ticketPng) {
            recipients.add(to);
        }
    }

    @Test
    void reviewsRegistrationsAndSendsTicketsOnAcceptance() throws Exception {
        RecordingEmail email = new RecordingEmail();
        TestSupport.Services services = TestSupport.services(TestSupport.initializedConfig(dir), email);
        services.registration().register(
                TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com"),
                "203.0.113.5");

        String token = TestSupport.adminLogin(services.router());

        JsonObject listPayload = new JsonObject();
        listPayload.addProperty("status", "pending");
        Message.Response list = TestSupport.call(services.router(), Command.ADMIN_LIST_REGISTRATIONS,
                listPayload, token);
        assertTrue(list.success());
        assertEquals(1, list.payload().getAsJsonArray("rows").size());
        assertEquals(1, list.payload().getAsJsonObject("counts").get("pending").getAsInt());
        long registrationId = list.payload().getAsJsonArray("rows").get(0)
                .getAsJsonObject().get("id").getAsLong();

        JsonObject proofPayload = new JsonObject();
        proofPayload.addProperty("registrationId", registrationId);
        Message.Response proof = TestSupport.call(services.router(), Command.ADMIN_GET_PAYMENT_PROOF,
                proofPayload, token);
        assertTrue(proof.success());
        assertTrue(Base64.getDecoder().decode(proof.payload().get("data").getAsString()).length > 0);

        JsonObject decision = new JsonObject();
        decision.addProperty("registrationId", registrationId);
        decision.addProperty("action", "accept");
        decision.addProperty("note", "paid");
        Message.Response decided = TestSupport.call(services.router(), Command.ADMIN_DECIDE,
                decision, token);
        assertTrue(decided.success());
        assertEquals("accepted", decided.payload().get("status").getAsString());
        assertEquals(List.of("ahmed@example.com"), email.recipients);

        try (Connection connection = Database.openExisting(services.config().database)) {
            Repositories.AttendeeRow attendee =
                    Repositories.Attendees.findByRegistration(connection, registrationId).get(0);
            assertTrue(attendee.emailSent());

            JsonObject qrPayload = new JsonObject();
            qrPayload.addProperty("attendeeId", attendee.id());
            Message.Response qr = TestSupport.call(services.router(), Command.ADMIN_GET_TICKET_QR,
                    qrPayload, token);
            assertTrue(qr.success());
            assertEquals("image/png", qr.payload().get("mimeType").getAsString());

            Message.Response resent = TestSupport.call(services.router(), Command.ADMIN_RESEND_TICKET,
                    qrPayload, token);
            assertTrue(resent.success());
            assertTrue(resent.payload().get("sent").getAsBoolean());
        }
        assertEquals(2, email.recipients.size());
    }

    @Test
    void requiresASessionAndValidCredentials() throws Exception {
        TestSupport.Services services = TestSupport.services(TestSupport.initializedConfig(dir),
                new EmailSender.Disabled());

        Message.Response unauthorized = TestSupport.call(services.router(),
                Command.ADMIN_LIST_REGISTRATIONS, new JsonObject(), null);
        assertEquals(ResponseCode.UNAUTHORIZED, unauthorized.code());

        JsonObject badCredentials = new JsonObject();
        badCredentials.addProperty("username", TestSupport.ADMIN_USER);
        badCredentials.addProperty("password", "wrong");
        assertEquals(ResponseCode.UNAUTHORIZED,
                TestSupport.call(services.router(), Command.ADMIN_LOGIN, badCredentials, null).code());

        String token = TestSupport.adminLogin(services.router());
        JsonObject logout = TestSupport.call(services.router(), Command.LOGOUT, new JsonObject(), token).payload();
        assertTrue(logout.get("loggedOut").getAsBoolean());
        assertEquals(ResponseCode.UNAUTHORIZED,
                TestSupport.call(services.router(), Command.ADMIN_LIST_REGISTRATIONS,
                        new JsonObject(), token).code());
    }

    @Test
    void managesVolunteers() throws Exception {
        TestSupport.Services services = TestSupport.services(TestSupport.initializedConfig(dir),
                new EmailSender.Disabled());
        String token = TestSupport.adminLogin(services.router());

        JsonObject add = new JsonObject();
        add.addProperty("name", "Volunteer One");
        Message.Response added = TestSupport.call(services.router(), Command.ADMIN_ADD_VOLUNTEER,
                add, token);
        assertTrue(added.success());
        long volunteerId = added.payload().get("id").getAsLong();
        String volunteerToken = added.payload().get("token").getAsString();
        assertFalse(volunteerToken.isBlank());

        Message.Response listed = TestSupport.call(services.router(), Command.ADMIN_LIST_VOLUNTEERS,
                new JsonObject(), token);
        assertEquals(1, listed.payload().getAsJsonArray("volunteers").size());

        JsonObject toggle = new JsonObject();
        toggle.addProperty("volunteerId", volunteerId);
        toggle.addProperty("active", false);
        Message.Response toggled = TestSupport.call(services.router(), Command.ADMIN_TOGGLE_VOLUNTEER,
                toggle, token);
        assertTrue(toggled.success());
        assertFalse(toggled.payload().get("active").getAsBoolean());
    }
}
