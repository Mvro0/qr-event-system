package com.qrevent.server.service;

import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Command;
import com.qrevent.common.protocol.JsonCodec;
import com.qrevent.common.protocol.Response;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.db.Database;
import com.qrevent.server.db.RegistrationWriteLock;
import com.qrevent.server.image.ImageProcessor;
import com.qrevent.server.image.PaymentProofProcessor;
import com.qrevent.server.protocol.RequestRouter;
import com.qrevent.server.security.AttendeeTokenGenerator;
import com.qrevent.server.security.RegistrationRateLimiter;
import com.qrevent.server.support.TestSupport;
import com.qrevent.server.validation.RegistrationValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistrationServiceTest {

    private static final Pattern STORED_NAME = Pattern.compile("[0-9a-f]{32}\\.jpg");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{22}");

    @TempDir
    Path tempDir;

    private ServerConfig config;
    private ImageProcessor imageProcessor;
    private RegistrationService service;

    @BeforeEach
    void setUp() throws Exception {
        config = TestSupport.initializedConfig(tempDir, 9443, TestSupport.testTlsConfig())
                .withMaxSeats(10)
                .withMaxCompanions(2);
        imageProcessor = new ImageProcessor(config.getUploadsDir(), 1);
        service = TestSupport.newRegistrationService(config, imageProcessor);
    }

    @Test
    void registersPendingRegistrationAttendeesAndStoredJpeg() throws Exception {
        JsonObject payload = TestSupport.registrationPayload(
                "  Ahmed Ali  ",
                "+20 101-234-5678",
                "Ahmed@Example.com",
                TestSupport.companion(" Mona Hassan ", "Mona@Example.com"),
                TestSupport.companion("Omar Ali", "omar@example.com"));

        long id = service.register(payload, "203.0.113.5");

        try (Connection connection = Database.openExisting(config.getDatabasePath())) {
            try (PreparedStatement stmt = connection.prepareStatement(
                    "SELECT name, phone, email, status, payment_file, note, created_at, decided_at "
                            + "FROM registrations WHERE id = ?")) {
                stmt.setLong(1, id);
                try (ResultSet rs = stmt.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("Ahmed Ali", rs.getString("name"));
                    assertEquals("01012345678", rs.getString("phone"));
                    assertEquals("ahmed@example.com", rs.getString("email"));
                    assertEquals("pending", rs.getString("status"));
                    assertTrue(STORED_NAME.matcher(rs.getString("payment_file")).matches());
                    assertEquals(null, rs.getString("note"));
                    assertNotNull(rs.getString("created_at"));
                    assertEquals(null, rs.getString("decided_at"));
                }
            }

            List<String> tokens = new ArrayList<>();
            try (PreparedStatement stmt = connection.prepareStatement(
                    "SELECT name, email, is_leader, token, email_sent, used, used_at, scanned_by "
                            + "FROM attendees WHERE reg_id = ? ORDER BY is_leader DESC, id")) {
                stmt.setLong(1, id);
                try (ResultSet rs = stmt.executeQuery()) {
                    List<String[]> rows = new ArrayList<>();
                    while (rs.next()) {
                        rows.add(new String[]{
                                rs.getString("name"),
                                rs.getString("email"),
                                String.valueOf(rs.getInt("is_leader")),
                                rs.getString("token"),
                                String.valueOf(rs.getInt("email_sent")),
                                String.valueOf(rs.getInt("used")),
                                rs.getString("used_at"),
                                rs.getString("scanned_by")});
                        tokens.add(rs.getString("token"));
                    }
                    assertEquals(3, rows.size());
                    assertArrayEqualsRow(new String[]{"Ahmed Ali", "ahmed@example.com", "1",
                            rows.get(0)[3], "0", "0", null, null}, rows.get(0));
                    assertArrayEqualsRow(new String[]{"Mona Hassan", "mona@example.com", "0",
                            rows.get(1)[3], "0", "0", null, null}, rows.get(1));
                    assertArrayEqualsRow(new String[]{"Omar Ali", "omar@example.com", "0",
                            rows.get(2)[3], "0", "0", null, null}, rows.get(2));
                }
            }
            assertEquals(3, new HashSet<>(tokens).size());
            for (String token : tokens) {
                assertTrue(TOKEN.matcher(token).matches(), "Unexpected token: " + token);
            }
        }

        assertEquals(1, countFiles(config.getUploadsDir()));
        try (Stream<Path> files = Files.list(config.getUploadsDir())) {
            Path stored = files.findFirst().orElseThrow();
            assertTrue(STORED_NAME.matcher(stored.getFileName().toString()).matches());
            var image = TestSupport.readImage(stored);
            assertEquals(200, image.getWidth());
            assertEquals(150, image.getHeight());
            assertFalse(image.getColorModel().hasAlpha());
        }
    }

    @Test
    void routerReturnsRegistrationIdAndPendingStatus() throws Exception {
        RequestRouter router = RequestRouter.forPhase2(new JsonCodec(), new PublicConfigService(config), service);
        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com");

        Response response = router.handle(TestSupport.frame(
                TestSupport.envelope(Command.REGISTER, "req-register", payload)), "203.0.113.5");

        assertTrue(response.isSuccess());
        assertEquals(ResponseCode.OK, response.getCode());
        assertEquals("req-register", response.getRequestId());
        long id = response.getPayload().get("registrationId").getAsLong();
        assertTrue(id >= 1);
        assertEquals("pending", response.getPayload().get("status").getAsString());
        assertEquals(Set.of("registrationId", "status"), response.getPayload().keySet());
    }

    @Test
    void blocksActiveDuplicateEmailsWithoutRevealingEmailAndCleansUpImage() throws Exception {
        String leaderEmail = "leader@example.com";
        String companionEmail = "companion@example.com";
        service.register(TestSupport.registrationPayload("Ahmed Ali", "01012345678", leaderEmail,
                TestSupport.companion("Mona Hassan", companionEmail)), "203.0.113.5");
        int uploadsBefore = countFiles(config.getUploadsDir());

        ServiceException leaderDuplicate = assertThrows(ServiceException.class,
                () -> service.register(TestSupport.registrationPayload("Another Person", "01112345678",
                        "LEADER@EXAMPLE.COM"), "203.0.113.5"));
        assertEquals(ResponseCode.CONFLICT, leaderDuplicate.getCode());
        assertFalse(leaderDuplicate.getMessage().contains(leaderEmail));
        assertFalse(leaderDuplicate.getMessage().toLowerCase().contains("leader@"));
        assertFalse(leaderDuplicate.getMessage().contains("ahmed"));

        ServiceException companionDuplicate = assertThrows(ServiceException.class,
                () -> service.register(TestSupport.registrationPayload("Third Person", "01212345678",
                        "third@example.com", TestSupport.companion("Other Name", "Companion@Example.com")),
                        "203.0.113.5"));
        assertEquals(ResponseCode.CONFLICT, companionDuplicate.getCode());
        assertFalse(companionDuplicate.getMessage().toLowerCase().contains("companion@"));
        assertFalse(companionDuplicate.getMessage().contains(companionEmail));

        assertEquals(1, countRows("registrations"));
        assertEquals(2, countRows("attendees"));
        assertEquals(uploadsBefore, countFiles(config.getUploadsDir()));
    }

    @Test
    void rejectedRegistrationReleasesEmailAndSeatsButAcceptedBlocksEmail() throws Exception {
        long rejectedId = insertManualRegistration("rejected", "reused@example.com", 1);
        assertEquals(rejectedId, 1L);

        long newId = service.register(TestSupport.registrationPayload("Ahmed Ali", "01012345678",
                "Reused@Example.com"), "203.0.113.5");
        assertTrue(newId > rejectedId);

        ServiceException duplicate = assertThrows(ServiceException.class,
                () -> service.register(TestSupport.registrationPayload("Second Person", "01112345678",
                        "reused@example.com"), "203.0.113.5"));
        assertEquals(ResponseCode.CONFLICT, duplicate.getCode());

        insertManualRegistration("accepted", "accepted@example.com", 1);
        ServiceException acceptedDuplicate = assertThrows(ServiceException.class,
                () -> service.register(TestSupport.registrationPayload("Third Person", "01212345678",
                        "accepted@example.com"), "203.0.113.5"));
        assertEquals(ResponseCode.CONFLICT, acceptedDuplicate.getCode());
        assertEquals(3, countRows("registrations"));
    }

    @Test
    void enforcesCapacityForWholeRequestAndReleasesRejectedSeats() throws Exception {
        ServerConfig smallConfig = TestSupport.initializedConfig(tempDir.resolve("capacity"), 9444,
                        TestSupport.testTlsConfig())
                .withMaxSeats(2)
                .withMaxCompanions(2);
        ImageProcessor smallImages = new ImageProcessor(smallConfig.getUploadsDir(), 1);
        RegistrationService smallService = TestSupport.newRegistrationService(smallConfig, smallImages);

        smallService.register(TestSupport.registrationPayload("First Leader", "01012345678",
                "first@example.com", TestSupport.companion("First Companion", "first-comp@example.com")),
                "203.0.113.5");
        assertEquals(1, countFiles(smallConfig.getUploadsDir()));

        ServiceException overCompanions = assertThrows(ServiceException.class,
                () -> smallService.register(TestSupport.registrationPayload("Second Leader", "01112345678",
                        "second@example.com", TestSupport.companion("Second Companion", "second-comp@example.com")),
                        "203.0.113.5"));
        assertEquals(ResponseCode.CAPACITY_FULL, overCompanions.getCode());
        assertEquals(1, countRows(smallConfig, "registrations"));
        assertEquals(2, countRows(smallConfig, "attendees"));
        assertEquals(1, countFiles(smallConfig.getUploadsDir()));

        ServiceException singleOver = assertThrows(ServiceException.class,
                () -> smallService.register(TestSupport.registrationPayload("Third Leader", "01212345678",
                        "third@example.com"), "203.0.113.5"));
        assertEquals(ResponseCode.CAPACITY_FULL, singleOver.getCode());
        assertEquals(1, countFiles(smallConfig.getUploadsDir()));

        execute(smallConfig, "UPDATE registrations SET status='rejected' WHERE email='first@example.com'");
        long afterReject = smallService.register(TestSupport.registrationPayload("Fourth Leader", "01512345678",
                "fourth@example.com"), "203.0.113.5");
        assertTrue(afterReject > 1);
        assertEquals(2, countRows(smallConfig, "registrations"));
        assertEquals(3, countRows(smallConfig, "attendees"));
    }

    @Test
    void rateLimitCheckedBeforeValidationAndAttemptsRecordedOnlyAfterValidFields() throws Exception {
        ServerConfig limitedConfig = TestSupport.initializedConfig(tempDir.resolve("rate"), 9445,
                        TestSupport.testTlsConfig())
                .withRateLimit(1, 3600, false);
        ImageProcessor limitedImages = new ImageProcessor(limitedConfig.getUploadsDir(), 1);
        RegistrationService limitedService = TestSupport.newRegistrationService(limitedConfig, limitedImages);
        String ip = "198.51.100.7";

        JsonObject invalid = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "bad-email");
        ServiceException validationError = assertThrows(ServiceException.class,
                () -> limitedService.register(invalid, ip));
        assertEquals(ResponseCode.VALIDATION_ERROR, validationError.getCode());

        limitedService.register(TestSupport.registrationPayload("Valid Person", "01012345678",
                "valid@example.com"), ip);
        assertEquals(1, countRows(limitedConfig, "registrations"));

        ServiceException rateLimited = assertThrows(ServiceException.class,
                () -> limitedService.register(TestSupport.registrationPayload("Blocked Person", "01112345678",
                        "blocked@example.com"), ip));
        assertEquals(ResponseCode.RATE_LIMITED, rateLimited.getCode());

        ServiceException blockedBeforeValidation = assertThrows(ServiceException.class,
                () -> limitedService.register(invalid, ip));
        assertEquals(ResponseCode.RATE_LIMITED, blockedBeforeValidation.getCode());

        assertEquals(1, countRows(limitedConfig, "registrations"));
        assertEquals(1, countFiles(limitedConfig.getUploadsDir()));
    }

    @Test
    void rollsBackAllWritesAndDeletesStoredImageWhenTransactionFails() throws Exception {
        execute(config, "CREATE TRIGGER fail_boom BEFORE INSERT ON attendees "
                + "WHEN NEW.email = 'boom@example.com' "
                + "BEGIN SELECT RAISE(ABORT, 'forced failure'); END");

        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "leader@example.com",
                TestSupport.companion("Boom Person", "boom@example.com"));
        ServiceException ex = assertThrows(ServiceException.class, () -> service.register(payload, "203.0.113.5"));
        assertEquals(ResponseCode.INTERNAL_ERROR, ex.getCode());
        assertFalse(ex.getMessage().contains("forced failure"));

        assertEquals(0, countRows("registrations"));
        assertEquals(0, countRows("attendees"));
        assertEquals(0, countFiles(config.getUploadsDir()));

        execute(config, "DROP TRIGGER fail_boom");
        long id = service.register(payload, "203.0.113.5");
        assertTrue(id >= 1);
        assertEquals(1, countRows("registrations"));
        assertEquals(2, countRows("attendees"));
    }

    @Test
    void retriesTokenGenerationToGuaranteeDistinctTokens() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        SecureRandom deterministic = new SecureRandom() {
            @Override
            public synchronized void nextBytes(byte[] bytes) {
                int call = calls.incrementAndGet();
                Arrays.fill(bytes, (byte) (call <= 2 ? 1 : 2));
            }
        };
        calls.set(0);
        RegistrationService tokenService = new RegistrationService(
                config,
                new RegistrationValidator(config.getMaxCompanions()),
                new PaymentProofProcessor(),
                imageProcessor,
                new RegistrationWriteLock(),
                new AttendeeTokenGenerator(deterministic),
                new RegistrationRateLimiter(10, 3600, true, 100));

        long id = tokenService.register(TestSupport.registrationPayload("Ahmed Ali", "01012345678",
                "tokens@example.com", TestSupport.companion("Mona Hassan", "tokens2@example.com")),
                "203.0.113.5");

        List<String> tokens = new ArrayList<>();
        try (Connection connection = Database.openExisting(config.getDatabasePath());
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT token FROM attendees WHERE reg_id = ? ORDER BY is_leader DESC, id")) {
            statement.setLong(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    tokens.add(rs.getString(1));
                }
            }
        }
        assertEquals(2, tokens.size());
        assertEquals(2, new HashSet<>(tokens).size());
        assertTrue(tokens.contains("AQEBAQEBAQEBAQEBAQEBAQ"), "Expected first deterministic token in " + tokens);
        assertTrue(tokens.contains("AgICAgICAgICAgICAgICAg"), "Expected retried token in " + tokens);
        assertEquals(3, calls.get());
    }

    @Test
    void storesSqlMetacharactersLiterallyAndIgnoresClientFilename() throws Exception {
        String maliciousName = "O'Brien'); DROP TABLE registrations;--";
        JsonObject payload = TestSupport.registrationPayload(maliciousName, "01012345678",
                "o'brien@example.com");
        payload.getAsJsonObject("paymentProof").addProperty("fileName", "../../outside.jpg");
        payload.getAsJsonObject("paymentProof").addProperty("mimeType", "image/jpeg");

        long id = service.register(payload, "203.0.113.5");

        try (Connection connection = Database.openExisting(config.getDatabasePath());
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT name, email, payment_file FROM registrations WHERE id = ?")) {
            statement.setLong(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(maliciousName, rs.getString("name"));
                assertEquals("o'brien@example.com", rs.getString("email"));
                assertTrue(STORED_NAME.matcher(rs.getString("payment_file")).matches());
            }
        }
        assertTrue(Files.isDirectory(config.getUploadsDir()));
        assertEquals(1, countFiles(config.getUploadsDir()));
        assertFalse(Files.exists(tempDir.resolve("outside.jpg")));
        assertFalse(Files.exists(tempDir.resolve("data").resolve("outside.jpg")));
        assertEquals(1, countRows("registrations"));
        assertEquals(1, countRows("attendees"));

        // Tables still exist and prepared queries still behave normally.
        ServiceException duplicate = assertThrows(ServiceException.class,
                () -> service.register(TestSupport.registrationPayload("Other Person", "01112345678",
                        "o'brien@example.com"), "203.0.113.5"));
        assertEquals(ResponseCode.CONFLICT, duplicate.getCode());
    }

    @Test
    void oversizedPaymentProofMapsToPayloadTooLargeWithoutPersistingAnything() throws Exception {
        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "large@example.com");
        payload.getAsJsonObject("paymentProof").addProperty("data",
                "A".repeat(com.qrevent.server.image.PaymentProofProcessor.MAX_ENCODED_LENGTH + 4));

        ServiceException ex = assertThrows(ServiceException.class, () -> service.register(payload, "203.0.113.5"));
        assertEquals(ResponseCode.PAYLOAD_TOO_LARGE, ex.getCode());
        assertEquals(0, countRows("registrations"));
        assertEquals(0, countRows("attendees"));
        assertEquals(0, countFiles(config.getUploadsDir()));
        assertEquals(1, imageProcessor.availablePermits());
    }

    @Test
    void busyDatabaseMapsToServerBusyAndDeletesStoredImage() throws Exception {
        long uploadsBefore = countFiles(config.getUploadsDir());
        try (Connection locker = Database.openExisting(config.getDatabasePath())) {
            try (Statement statement = locker.createStatement()) {
                statement.execute("BEGIN IMMEDIATE");
            }
            try {
                JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678",
                        "busy@example.com");
                ServiceException ex = assertThrows(ServiceException.class,
                        () -> service.register(payload, "203.0.113.5"));
                assertEquals(ResponseCode.SERVER_BUSY, ex.getCode());
            } finally {
                try (Statement statement = locker.createStatement()) {
                    statement.execute("ROLLBACK");
                } catch (SQLException ignored) {
                    // Best-effort cleanup of the test lock.
                }
            }
        }
        assertEquals(0, countRows("registrations"));
        assertEquals(uploadsBefore, countFiles(config.getUploadsDir()));
    }

    private long insertManualRegistration(String status, String leaderEmail, int seats) throws Exception {
        try (Connection connection = Database.openExisting(config.getDatabasePath())) {
            long regId;
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO registrations(name, phone, email, status, payment_file) VALUES (?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                statement.setString(1, "Manual Person");
                statement.setString(2, "01012345678");
                statement.setString(3, leaderEmail);
                statement.setString(4, status);
                statement.setString(5, "manual.jpg");
                statement.executeUpdate();
                try (ResultSet keys = statement.getGeneratedKeys()) {
                    keys.next();
                    regId = keys.getLong(1);
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO attendees(reg_id, name, email, is_leader, token) VALUES (?,?,?,?,?)")) {
                for (int i = 0; i < seats; i++) {
                    statement.setLong(1, regId);
                    statement.setString(2, "Manual Person " + i);
                    statement.setString(3, i == 0 ? leaderEmail : "manual" + i + "-" + regId + "@example.com");
                    statement.setInt(4, i == 0 ? 1 : 0);
                    statement.setString(5, "manual-token-" + regId + "-" + i);
                    statement.executeUpdate();
                }
            }
            return regId;
        }
    }

    private void execute(ServerConfig target, String sql) throws Exception {
        try (Connection connection = Database.openExisting(target.getDatabasePath());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private int countRows(String table) throws Exception {
        return countRows(config, table);
    }

    private static int countRows(ServerConfig target, String table) throws Exception {
        try (Connection connection = Database.openExisting(target.getDatabasePath());
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static int countFiles(Path directory) throws Exception {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(directory)) {
            return (int) files.count();
        }
    }

    private static void assertArrayEqualsRow(String[] expected, String[] actual) {
        assertEquals(Arrays.asList(expected), Arrays.asList(actual));
    }
}
