package com.qrevent.server.net;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Command;
import com.qrevent.common.protocol.FrameCodec;
import com.qrevent.common.protocol.ProtocolConstants;
import com.qrevent.common.protocol.Response;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.ServerRuntime;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TlsServerTest {

    @TempDir
    Path tempDir;

    private ServerRuntime runtime;
    private int port;

    @AfterEach
    void tearDown() {
        if (runtime != null) {
            runtime.close();
            runtime = null;
        }
    }

    private ServerRuntime start(ServerConfig config) throws Exception {
        port = config.getTcpPort();
        runtime = ServerRuntime.start(config);
        return runtime;
    }

    private ServerRuntime startDefault() throws Exception {
        return start(TestSupport.initializedConfig(tempDir.resolve("server"), TestSupport.freePort(),
                TestSupport.testTlsConfig()));
    }

    private SSLSocket connect(String... protocols) throws Exception {
        return TestSupport.connectTls(port, protocols, true);
    }

    private static JsonObject pingEnvelope(String requestId) {
        return TestSupport.envelope(Command.PING, requestId, new JsonObject());
    }

    private static byte[] readAll(Socket socket, int maxBytes) throws IOException {
        socket.setSoTimeout(5000);
        InputStream input = socket.getInputStream();
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        try {
            while (output.size() < maxBytes) {
                int value = input.read();
                if (value < 0) {
                    break;
                }
                output.write(value);
            }
        } catch (SocketTimeoutException ignored) {
            // Return what was read; a server that stays silent also fails the assertions.
        } catch (IOException ignored) {
            // A reset after the TLS alert is an expected rejection path.
        }
        return output.toByteArray();
    }

    @Test
    void negotiatesTls13AndTls12AndServesPublicCommands() throws Exception {
        ServerRuntime started = startDefault();
        assertTrue(started.isRunning());
        assertEquals(port, started.getTcpPort());

        for (String protocol : List.of("TLSv1.3", "TLSv1.2")) {
            try (SSLSocket socket = connect(protocol)) {
                assertEquals(protocol, socket.getSession().getProtocol());
                FrameCodec codec = TestSupport.codec(socket);

                Response ping = TestSupport.sendAndReceive(codec, pingEnvelope("req-ping-" + protocol));
                assertTrue(ping.isSuccess());
                assertEquals(ResponseCode.OK, ping.getCode());
                assertEquals(ProtocolConstants.PROTOCOL_VERSION, ping.getVersion());
                assertEquals("req-ping-" + protocol, ping.getRequestId());
                assertTrue(ping.getPayload().get("pong").getAsBoolean());

                Response config = TestSupport.sendAndReceive(codec,
                        TestSupport.envelope(Command.GET_PUBLIC_CONFIG, "req-config-" + protocol, null));
                assertTrue(config.isSuccess());
                assertEquals("req-config-" + protocol, config.getRequestId());
                JsonObject payload = config.getPayload();
                assertEquals("Event", payload.get("eventName").getAsString());
                assertEquals(0, payload.get("price").getAsInt());
                assertFalse(payload.get("closed").getAsBoolean());
                assertTrue(payload.get("badge").isJsonNull());
                assertEquals(4, payload.get("maxCompanions").getAsInt());
                assertTrue(payload.has("paymentNote"));
                assertTrue(payload.has("vodafoneCash"));
                assertTrue(payload.has("instapay"));
            }
        }
        waitFor(() -> runtime.activeConnectionCount() == 0, 3000);
    }

    @Test
    void rejectsUntrustedCertificatesAndPlaintextConnections() throws Exception {
        startDefault();

        // Client that trusts only the unrelated mismatch certificate must fail
        // the handshake against the default server certificate.
        KeyStore trustedStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(TestSupport.resourcePath("/tls/client-truststore.p12"))) {
            trustedStore.load(input, TestSupport.KEYSTORE_PASSWORD.toCharArray());
        }
        KeyStore unrelatedTrust = KeyStore.getInstance("PKCS12");
        unrelatedTrust.load(null, null);
        unrelatedTrust.setCertificateEntry("mismatch", trustedStore.getCertificate("mismatch"));
        TrustManagerFactory trustFactory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustFactory.init(unrelatedTrust);
        SSLContext untrustingContext = SSLContext.getInstance("TLS");
        untrustingContext.init(null, trustFactory.getTrustManagers(), null);
        try (SSLSocket socket = (SSLSocket) untrustingContext.getSocketFactory().createSocket()) {
            socket.setSoTimeout(5000);
            socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            assertThrows(SSLHandshakeException.class, socket::startHandshake);
        }

        // Plaintext protocol bytes are never answered as a protocol frame.
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            plain.setSoTimeout(5000);
            byte[] plaintext = TestSupport.wireFrame(TestSupport.frame(pingEnvelope("plaintext-ping")));
            plain.getOutputStream().write(plaintext);
            plain.getOutputStream().flush();
            byte[] reply = readAll(plain, 1024);
            String replyText = new String(reply, StandardCharsets.ISO_8859_1);
            assertFalse(replyText.contains("\"pong\""));
            assertFalse(replyText.contains("\"success\""));
            assertFalse(replyText.contains("\"version\""));
        }

        // The server remains healthy for legitimate TLS clients.
        try (SSLSocket socket = connect("TLSv1.3")) {
            FrameCodec codec = TestSupport.codec(socket);
            assertTrue(TestSupport.sendAndReceive(codec, pingEnvelope("after-rejects")).isSuccess());
        }
    }

    @Test
    void rejectsHostnameMismatchWhenHostnameVerificationIsEnabled() throws Exception {
        ServerConfig mismatchConfig = TestSupport.initializedConfig(tempDir.resolve("mismatch"),
                TestSupport.freePort(), TestSupport.tlsConfig(TestSupport.mismatchKeystorePath()));
        start(mismatchConfig);

        try (SSLSocket socket = (SSLSocket) TestSupport.clientSslContext().getSocketFactory().createSocket()) {
            socket.setSoTimeout(5000);
            socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            javax.net.ssl.SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(parameters);
            assertThrows(SSLHandshakeException.class, socket::startHandshake);
        }

        // Without hostname verification the same test certificate is trusted and works.
        try (SSLSocket socket = TestSupport.connectTls(port, "127.0.0.1",
                new String[]{"TLSv1.3"}, false)) {
            FrameCodec codec = TestSupport.codec(socket);
            assertTrue(TestSupport.sendAndReceive(codec, pingEnvelope("no-hostname-check")).isSuccess());
        }
    }

    @Test
    void keepsConnectionSynchronizedAfterMalformedFramesAndMapsEnvelopeErrors() throws Exception {
        startDefault();
        try (SSLSocket socket = connect("TLSv1.3")) {
            FrameCodec codec = TestSupport.codec(socket);

            codec.writeFrame("{\"version\":1,".getBytes(StandardCharsets.UTF_8));
            Response malformed = TestSupport.parseResponse(codec.readFrame());
            assertFalse(malformed.isSuccess());
            assertEquals(ResponseCode.PROTOCOL_ERROR, malformed.getCode());
            assertEquals(null, malformed.getRequestId());

            codec.writeFrame("[]".getBytes(StandardCharsets.UTF_8));
            Response array = TestSupport.parseResponse(codec.readFrame());
            assertEquals(ResponseCode.PROTOCOL_ERROR, array.getCode());
            assertEquals(null, array.getRequestId());

            codec.writeFrame(new byte[]{(byte) 0xFF, (byte) 0xFE, 0x00});
            Response invalidUtf8 = TestSupport.parseResponse(codec.readFrame());
            assertEquals(ResponseCode.PROTOCOL_ERROR, invalidUtf8.getCode());

            JsonObject wrongVersion = pingEnvelope("req-version");
            wrongVersion.addProperty("version", 2);
            Response version = TestSupport.sendAndReceive(codec, wrongVersion);
            assertEquals(ResponseCode.PROTOCOL_ERROR, version.getCode());
            assertEquals("req-version", version.getRequestId());

            JsonObject unknown = pingEnvelope("req-unknown");
            unknown.addProperty("command", "NO_SUCH_COMMAND");
            Response unknownResponse = TestSupport.sendAndReceive(codec, unknown);
            assertEquals(ResponseCode.UNKNOWN_COMMAND, unknownResponse.getCode());
            assertEquals("req-unknown", unknownResponse.getRequestId());

            JsonObject unimplemented = TestSupport.envelope(Command.ADMIN_LOGIN, "req-admin", null);
            Response adminResponse = TestSupport.sendAndReceive(codec, unimplemented);
            assertEquals(ResponseCode.UNKNOWN_COMMAND, adminResponse.getCode());
            assertEquals("req-admin", adminResponse.getRequestId());

            // The stream is still synchronized and usable after all errors.
            Response valid = TestSupport.sendAndReceive(codec, pingEnvelope("req-valid-after-errors"));
            assertTrue(valid.isSuccess());
            assertTrue(valid.getPayload().get("pong").getAsBoolean());
        }
    }

    @Test
    void sendsProtocolErrorAndClosesOnInvalidFrameLengths() throws Exception {
        startDefault();

        for (int header : new int[]{0, -1, ProtocolConstants.MAX_FRAME_SIZE + 1}) {
            try (SSLSocket socket = connect("TLSv1.3")) {
                OutputStream raw = socket.getOutputStream();
                raw.write(new byte[]{
                        (byte) (header >>> 24),
                        (byte) (header >>> 16),
                        (byte) (header >>> 8),
                        (byte) header});
                raw.flush();

                FrameCodec codec = TestSupport.codec(socket);
                Response error = TestSupport.parseResponse(codec.readFrame());
                assertFalse(error.isSuccess());
                assertEquals(ResponseCode.PROTOCOL_ERROR, error.getCode());
                assertEquals(null, error.getRequestId());
                assertTrue(error.getMessage().toLowerCase().contains("frame length"));
                assertTrue(TestSupport.isClosedFrame(codec), "Connection must close after invalid length " + header);
            }
        }

        assertTrue(runtime.isRunning());
        try (SSLSocket socket = connect("TLSv1.3")) {
            assertTrue(TestSupport.sendAndReceive(TestSupport.codec(socket), pingEnvelope("still-alive")).isSuccess());
        }
    }

    @Test
    void shutdownIsIdempotentAndClosesActiveConnections() throws Exception {
        ServerRuntime started = startDefault();
        SSLSocket socket = connect("TLSv1.3");
        FrameCodec codec = TestSupport.codec(socket);
        assertTrue(TestSupport.sendAndReceive(codec, pingEnvelope("before-shutdown")).isSuccess());
        assertTrue(started.activeConnectionCount() >= 1);

        started.shutdown();
        started.shutdown();
        started.close();
        assertFalse(started.isRunning());
        assertTrue(started.awaitTermination(5, TimeUnit.SECONDS));
        started.shutdown();

        assertTrue(TestSupport.isClosedFrame(codec));
        try {
            socket.close();
        } catch (IOException ignored) {
            // Already closed by the server.
        }
        waitFor(() -> started.activeConnectionCount() == 0, 3000);

        assertThrows(IOException.class, () -> TestSupport.connectTls(port, "127.0.0.1",
                new String[]{"TLSv1.3"}, true));
    }

    @Test
    void portInUseFailsStartupCleanly() throws Exception {
        try (ServerSocket occupied = new ServerSocket()) {
            occupied.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            int busyPort = occupied.getLocalPort();
            ServerConfig config = TestSupport.initializedConfig(tempDir.resolve("port-in-use"), busyPort,
                    TestSupport.testTlsConfig());

            IOException ex = assertThrows(IOException.class, () -> ServerRuntime.start(config));
            assertTrue(ex.getMessage().contains("Unable to bind"));
            assertTrue(ex.getMessage().contains(String.valueOf(busyPort)));
        }
    }

    @Test
    void servesConcurrentClientsIndependently() throws Exception {
        ServerRuntime started = startDefault();
        int clientCount = 6;
        int requestsPerClient = 5;
        ExecutorService executor = Executors.newFixedThreadPool(clientCount);
        CountDownLatch ready = new CountDownLatch(clientCount);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < clientCount; i++) {
                final int clientId = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    int successes = 0;
                    try (SSLSocket socket = connect("TLSv1.3")) {
                        FrameCodec codec = TestSupport.codec(socket);
                        for (int j = 0; j < requestsPerClient; j++) {
                            String requestId = "client-" + clientId + "-req-" + j;
                            Command command = (j % 2 == 0) ? Command.PING : Command.GET_PUBLIC_CONFIG;
                            Response response = TestSupport.sendAndReceive(codec,
                                    TestSupport.envelope(command, requestId, null));
                            assertTrue(response.isSuccess(), "Request failed: " + response);
                            assertEquals(requestId, response.getRequestId());
                            successes++;
                        }
                    }
                    return successes;
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<Integer> future : futures) {
                assertEquals(requestsPerClient, future.get(20, TimeUnit.SECONDS).intValue());
            }
        } finally {
            executor.shutdownNow();
        }
        assertTrue(started.isRunning());
        waitFor(() -> runtime.activeConnectionCount() == 0, 5000);
    }

    @Test
    void endToEndRegistrationConflictRateLimitAndSafeMessages() throws Exception {
        ServerConfig config = TestSupport.initializedConfig(tempDir.resolve("registration"), TestSupport.freePort(),
                        TestSupport.testTlsConfig())
                .withMaxSeats(10)
                .withMaxCompanions(2)
                .withRateLimit(3, 3600, false);
        start(config);

        try (SSLSocket socket = connect("TLSv1.3")) {
            FrameCodec codec = TestSupport.codec(socket);

            JsonObject first = TestSupport.registrationPayload("First Person", "+20 101 234 5678",
                    "First@Example.com", TestSupport.companion("First Companion", "companion@example.com"));
            Response created = TestSupport.sendAndReceive(codec,
                    TestSupport.envelope(Command.REGISTER, "req-reg-1", first));
            assertTrue(created.isSuccess(), "Unexpected response: " + created);
            assertEquals(Set.of("registrationId", "status"), created.getPayload().keySet());
            long registrationId = created.getPayload().get("registrationId").getAsLong();
            assertTrue(registrationId >= 1);
            assertEquals("pending", created.getPayload().get("status").getAsString());
            assertEquals(1, countFiles(config.getUploadsDir()));

            JsonObject duplicate = TestSupport.registrationPayload("Second Person", "01112345678",
                    "first@example.com");
            Response conflict = TestSupport.sendAndReceive(codec,
                    TestSupport.envelope(Command.REGISTER, "req-reg-2", duplicate));
            assertFalse(conflict.isSuccess());
            assertEquals(ResponseCode.CONFLICT, conflict.getCode());
            assertEquals("req-reg-2", conflict.getRequestId());
            assertFalse(conflict.getMessage().toLowerCase().contains("first@example.com"));
            assertFalse(conflict.getMessage().toLowerCase().contains("first person"));
            assertEquals("One of the email addresses is already registered", conflict.getMessage());
            assertEquals(1, countFiles(config.getUploadsDir()));

            JsonObject second = TestSupport.registrationPayload("Third Person", "01212345678",
                    "third@example.com");
            Response createdSecond = TestSupport.sendAndReceive(codec,
                    TestSupport.envelope(Command.REGISTER, "req-reg-3", second));
            assertTrue(createdSecond.isSuccess(), "Unexpected response: " + createdSecond);
            assertTrue(createdSecond.getPayload().get("registrationId").getAsLong() > registrationId);
            assertEquals(2, countFiles(config.getUploadsDir()));

            // Three attempts have now been made from this address (conflict included).
            JsonObject third = TestSupport.registrationPayload("Fourth Person", "01512345678",
                    "fourth@example.com");
            Response limited = TestSupport.sendAndReceive(codec,
                    TestSupport.envelope(Command.REGISTER, "req-reg-4", third));
            assertFalse(limited.isSuccess());
            assertEquals(ResponseCode.RATE_LIMITED, limited.getCode());
            assertEquals("req-reg-4", limited.getRequestId());

            // Blocked before validation: even an invalid payload gets RATE_LIMITED.
            JsonObject invalid = TestSupport.registrationPayload("X", "bad", "bad-email");
            Response stillLimited = TestSupport.sendAndReceive(codec,
                    TestSupport.envelope(Command.REGISTER, "req-reg-5", invalid));
            assertEquals(ResponseCode.RATE_LIMITED, stillLimited.getCode());
            assertEquals(2, countFiles(config.getUploadsDir()));

            Response publicConfig = TestSupport.sendAndReceive(codec,
                    TestSupport.envelope(Command.GET_PUBLIC_CONFIG, "req-config", null));
            assertTrue(publicConfig.isSuccess());
            assertEquals(2, publicConfig.getPayload().get("maxCompanions").getAsInt());
        }
    }

    @Test
    void timesOutSilentHandshakesAndIdleConnections() throws Exception {
        ServerConfig config = TestSupport.initializedConfig(tempDir.resolve("timeouts"), TestSupport.freePort(),
                        TestSupport.testTlsConfig())
                .withNetwork(2, 4, 1, 1, 1);
        start(config);

        // A TCP client that never starts TLS is closed after the handshake timeout.
        try (Socket silent = new Socket()) {
            silent.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            silent.setSoTimeout(5000);
            long startNanos = System.nanoTime();
            byte[] reply = readAll(silent, 1024);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            String replyText = new String(reply, StandardCharsets.ISO_8859_1);
            assertFalse(replyText.contains("\"success\""));
            assertFalse(replyText.contains("\"pong\""));
            assertTrue(elapsedMs >= 500, "Expected handshake to wait for timeout, closed after " + elapsedMs + " ms");
        }

        try (SSLSocket socket = connect("TLSv1.3")) {
            socket.setSoTimeout(5000);
            FrameCodec codec = TestSupport.codec(socket);
            assertTrue(TestSupport.sendAndReceive(codec, pingEnvelope("before-idle")).isSuccess());
            long startNanos = System.nanoTime();
            IOException ex = assertThrows(IOException.class, codec::readFrame);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertNotNull(ex);
            assertTrue(elapsedMs >= 500, "Expected idle connection to time out, closed after " + elapsedMs + " ms");
        }
        assertTrue(runtime.isRunning());
    }

    @Test
    void boundedWorkerQueueRejectsExcessConnectionsWithoutStoppingServer() throws Exception {
        ServerConfig config = TestSupport.initializedConfig(tempDir.resolve("bounded"), TestSupport.freePort(),
                        TestSupport.testTlsConfig())
                .withNetwork(1, 0, 5, 5, 1);
        start(config);

        try (SSLSocket first = connect("TLSv1.3")) {
            FrameCodec firstCodec = TestSupport.codec(first);
            assertTrue(TestSupport.sendAndReceive(firstCodec, pingEnvelope("occupies-worker")).isSuccess());

            // The only worker is now blocked reading from the first connection;
            // the synchronous queue rejects a second connection immediately.
            boolean secondFailed = false;
            try (SSLSocket second = connect("TLSv1.3")) {
                FrameCodec secondCodec = TestSupport.codec(second);
                try {
                    Response response = TestSupport.sendAndReceive(secondCodec, pingEnvelope("rejected"));
                    secondFailed = !response.isSuccess();
                } catch (IOException e) {
                    secondFailed = true;
                }
            } catch (IOException e) {
                secondFailed = true;
            }
            assertTrue(secondFailed, "Expected excess connection to be rejected while the worker is busy");

            // First connection still works; closing it frees the worker.
            assertTrue(TestSupport.sendAndReceive(firstCodec, pingEnvelope("still-served")).isSuccess());
        }

        waitFor(() -> runtime.activeConnectionCount() == 0, 3000);
        boolean acceptedAfterRelease = false;
        for (int attempt = 0; attempt < 20 && !acceptedAfterRelease; attempt++) {
            try (SSLSocket later = connect("TLSv1.3")) {
                acceptedAfterRelease = TestSupport.sendAndReceive(TestSupport.codec(later),
                        pingEnvelope("after-release")).isSuccess();
            } catch (IOException e) {
                Thread.sleep(100);
            }
        }
        assertTrue(acceptedAfterRelease, "Server should accept new clients once a worker is free");
        assertTrue(runtime.isRunning());
    }

    @Test
    void logsNeverContainSensitiveRegistrationOrCredentialData() throws Exception {
        ServerConfig config = TestSupport.initializedConfig(tempDir.resolve("logging"), TestSupport.freePort(),
                        TestSupport.testTlsConfig())
                .withMaxSeats(5);
        String keystorePassword = new String(config.getTls().getKeystorePassword());
        Logger logger = Logger.getLogger("com.qrevent.server");
        Level previousLevel = logger.getLevel();
        List<String> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                StringBuilder text = new StringBuilder(String.valueOf(record.getMessage()));
                if (record.getThrown() != null) {
                    text.append(' ').append(record.getThrown());
                    if (record.getThrown().getMessage() != null) {
                        text.append(' ').append(record.getThrown().getMessage());
                    }
                }
                records.add(text.toString());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.ALL);
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
        try {
            start(config);
            String email = "sensitive.person@example.com";
            String phone = "01098765432";
            String proof = TestSupport.base64(TestSupport.jpegBytes());
            try (SSLSocket socket = connect("TLSv1.3")) {
                FrameCodec codec = TestSupport.codec(socket);
                JsonObject payload = TestSupport.registrationPayload("Sensitive Person", phone, email);
                Response created = TestSupport.sendAndReceive(codec,
                        TestSupport.envelope(Command.REGISTER, "req-log-1", payload));
                assertTrue(created.isSuccess());
                Response duplicate = TestSupport.sendAndReceive(codec,
                        TestSupport.envelope(Command.REGISTER, "req-log-2",
                                TestSupport.registrationPayload("Sensitive Again", phone, email)));
                assertEquals(ResponseCode.CONFLICT, duplicate.getCode());
            }

            // Trigger rejections and errors that pass through connection and router logging.
            try (Socket plain = new Socket()) {
                plain.connect(new InetSocketAddress("127.0.0.1", port), 5000);
                plain.getOutputStream().write("not tls at all\r\n".getBytes(StandardCharsets.UTF_8));
                plain.getOutputStream().flush();
                readAll(plain, 256);
            }
            try (SSLSocket socket = connect("TLSv1.3")) {
                FrameCodec codec = TestSupport.codec(socket);
                codec.writeFrame("garbage".getBytes(StandardCharsets.UTF_8));
                assertEquals(ResponseCode.PROTOCOL_ERROR, TestSupport.parseResponse(codec.readFrame()).getCode());
                JsonObject malformedProof = TestSupport.registrationPayload("Bad Proof", "01011112222",
                        "badproof@example.com");
                malformedProof.getAsJsonObject("paymentProof").addProperty("data", "not-base64!");
                Response invalid = TestSupport.sendAndReceive(codec,
                        TestSupport.envelope(Command.REGISTER, "req-log-3", malformedProof));
                assertEquals(ResponseCode.VALIDATION_ERROR, invalid.getCode());
            }

            String combined = String.join("\n", records);
            assertFalse(combined.contains(email), "Logs leaked an email address");
            assertFalse(combined.contains("sensitive.person"), "Logs leaked an email local part");
            assertFalse(combined.contains(phone), "Logs leaked a phone number");
            assertFalse(combined.contains("Sensitive Person"), "Logs leaked a registrant name");
            assertFalse(combined.contains("not-base64!"), "Logs leaked payment-proof data");
            assertFalse(combined.contains(proof.substring(0, 32)), "Logs leaked payment-proof bytes");
            assertFalse(combined.contains(keystorePassword), "Logs leaked the keystore password");
            assertFalse(combined.contains("password="), "Logs leaked a password field");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    private static int countFiles(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(directory)) {
            return (int) files.count();
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier condition, long timeoutMillis)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(condition.getAsBoolean(), "Condition not met within " + timeoutMillis + " ms");
    }
}
