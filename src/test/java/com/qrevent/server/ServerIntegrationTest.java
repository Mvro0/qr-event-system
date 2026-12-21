package com.qrevent.server;

import com.google.gson.JsonObject;
import com.qrevent.Config;
import com.qrevent.TestSupport;
import com.qrevent.db.Database;
import com.qrevent.db.Repositories;
import com.qrevent.protocol.Codec;
import com.qrevent.protocol.Command;
import com.qrevent.protocol.Message;
import com.qrevent.protocol.ResponseCode;
import com.qrevent.tickets.EmailSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.sql.Connection;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end TLS test of the whole workflow: register, admin accept, ticket
 * email, volunteer check-in, and double-use rejection.
 */
class ServerIntegrationTest {

    @TempDir
    Path dir;

    @Test
    void fullWorkflowOverTls() throws Exception {
        Properties overrides = new Properties();
        overrides.setProperty("server.tcp.port", "0");
        overrides.setProperty("tls.keystore.path",
                resourcePath("/tls/server-keystore.p12").toString());
        overrides.setProperty("tls.keystore.password", TestSupport.KEYSTORE_PASSWORD);
        Config config = TestSupport.config(dir, overrides);
        Database.initialize(config.database);

        TestSupport.Services services = TestSupport.services(config, new EmailSender.Disabled());
        TlsServer server = new TlsServer(config, services.router());
        int port = server.start();
        try (SSLSocket socket = connect(port)) {
            // 1. Public ping.
            Message.Response pong = send(socket, Command.PING, new JsonObject(), null);
            assertTrue(pong.success());
            assertTrue(pong.payload().get("pong").getAsBoolean());

            // 2. Malformed JSON keeps the connection usable.
            Codec.writeFrame(socket.getOutputStream(),
                    "not json".getBytes(StandardCharsets.UTF_8));
            Message.Response malformed = receive(socket);
            assertEquals(ResponseCode.PROTOCOL_ERROR, malformed.code());
            assertTrue(send(socket, Command.PING, new JsonObject(), null).success());

            // 3. Register.
            Message.Response registered = send(socket, Command.REGISTER,
                    TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com"),
                    null);
            assertTrue(registered.success());
            long registrationId = registered.payload().get("registrationId").getAsLong();

            // 4. Admin signs in and lists the pending registration.
            JsonObject credentials = new JsonObject();
            credentials.addProperty("username", TestSupport.ADMIN_USER);
            credentials.addProperty("password", TestSupport.ADMIN_PASSWORD);
            Message.Response login = send(socket, Command.ADMIN_LOGIN, credentials, null);
            assertTrue(login.success());
            String adminToken = login.payload().get("sessionToken").getAsString();

            JsonObject list = new JsonObject();
            list.addProperty("status", "pending");
            Message.Response pending = send(socket, Command.ADMIN_LIST_REGISTRATIONS, list, adminToken);
            assertEquals(1, pending.payload().getAsJsonArray("rows").size());

            // 5. Accept (sends the ticket email through the disabled sender).
            JsonObject decision = new JsonObject();
            decision.addProperty("registrationId", registrationId);
            decision.addProperty("action", "accept");
            assertTrue(send(socket, Command.ADMIN_DECIDE, decision, adminToken).success());

            // 6. Create a volunteer.
            JsonObject addVolunteer = new JsonObject();
            addVolunteer.addProperty("name", "Volunteer One");
            Message.Response volunteer = send(socket, Command.ADMIN_ADD_VOLUNTEER,
                    addVolunteer, adminToken);
            String volunteerLink = volunteer.payload().get("token").getAsString();

            // 7. Volunteer signs in.
            JsonObject volunteerLogin = new JsonObject();
            volunteerLogin.addProperty("token", volunteerLink);
            Message.Response volunteerSession = send(socket, Command.VOLUNTEER_LOGIN,
                    volunteerLogin, null);
            assertTrue(volunteerSession.success());
            String volunteerToken = volunteerSession.payload().get("sessionToken").getAsString();

            // 8. Read the attendee token from the database and check the ticket in.
            String attendeeToken;
            long attendeeId;
            try (Connection connection = Database.openExisting(config.database)) {
                Repositories.AttendeeRow attendee =
                        Repositories.Attendees.findByRegistration(connection, registrationId).get(0);
                attendeeToken = attendee.token();
                attendeeId = attendee.id();
            }
            JsonObject scan = new JsonObject();
            scan.addProperty("qrContent", "QREVENT:TICKET:" + attendeeToken);
            Message.Response checkedIn = send(socket, Command.VOLUNTEER_CHECK_TICKET,
                    scan, volunteerToken);
            assertTrue(checkedIn.success());
            assertTrue(checkedIn.payload().get("checkedIn").getAsBoolean());
            assertEquals(attendeeId, checkedIn.payload().get("attendeeId").getAsLong());

            // 9. The same ticket cannot be used twice.
            Message.Response secondScan = send(socket, Command.VOLUNTEER_CHECK_TICKET,
                    scan, volunteerToken);
            assertEquals(ResponseCode.CONFLICT, secondScan.code());
        } finally {
            server.shutdown();
        }
    }

    private SSLSocket connect(int port) throws Exception {
        KeyStore trustStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = getClass().getResourceAsStream("/tls/client-truststore.p12")) {
            assertNotNull(input);
            trustStore.load(input, TestSupport.KEYSTORE_PASSWORD.toCharArray());
        }
        TrustManagerFactory trustManagers =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trustStore);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trustManagers.getTrustManagers(), null);

        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket();
        socket.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
        socket.setSoTimeout(5000);
        socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
        socket.startHandshake();
        return socket;
    }

    private static Message.Response send(SSLSocket socket, Command command,
                                         JsonObject payload, String token) throws Exception {
        Message.Request request = new Message.Request(1, "req-" + command,
                command, token, payload == null ? new JsonObject() : payload);
        Codec.writeFrame(socket.getOutputStream(),
                Codec.toJson(request).getBytes(StandardCharsets.UTF_8));
        return receive(socket);
    }

    private static Message.Response receive(SSLSocket socket) throws Exception {
        byte[] frame = Codec.readFrame(socket.getInputStream());
        return Codec.fromJson(new String(frame, StandardCharsets.UTF_8), Message.Response.class);
    }

    private Path resourcePath(String resource) throws Exception {
        try (InputStream input = getClass().getResourceAsStream(resource)) {
            assertNotNull(input);
            Path path = dir.resolve(resource.substring(resource.lastIndexOf('/') + 1));
            java.nio.file.Files.copy(input, path);
            return path;
        }
    }
}
