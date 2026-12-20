package com.qrevent.server.service;

import com.google.gson.JsonObject;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.db.Database;
import com.qrevent.server.db.SchemaManager;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicConfigServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void returnsConfiguredDefaultsWhenNoSettingsOrRegistrationsExist() throws Exception {
        Path properties = tempDir.resolve("event.properties");
        Files.writeString(properties, """
                database.path=%s
                runtime.uploads.dir=%s
                event.name=Tech Summit 2026
                event.maxSeats=2
                event.ticketPrice=75
                event.maxCompanions=3
                event.paymentNote=Configured note
                event.vodafoneCash=01000000000
                event.instapay=event@instapay
                """.formatted(
                tempDir.resolve("data/event.db").toString().replace("\\", "/"),
                tempDir.resolve("data/uploads").toString().replace("\\", "/")));
        ServerConfig config = ServerConfig.load(properties);
        SchemaManager.initializeNewDatabase(config.getDatabasePath());

        JsonObject payload = new PublicConfigService(config).getPublicConfig();

        assertEquals("Tech Summit 2026", payload.get("eventName").getAsString());
        assertEquals("Configured note", payload.get("paymentNote").getAsString());
        assertEquals("01000000000", payload.get("vodafoneCash").getAsString());
        assertEquals("event@instapay", payload.get("instapay").getAsString());
        assertEquals(75, payload.get("price").getAsInt());
        assertFalse(payload.get("closed").getAsBoolean());
        assertTrue(payload.get("badge").isJsonNull());
        assertEquals(3, payload.get("maxCompanions").getAsInt());
        assertEquals(java.util.Set.of("eventName", "paymentNote", "vodafoneCash", "instapay",
                "price", "closed", "badge", "maxCompanions"), payload.keySet());
    }

    @Test
    void settingsOverridePaymentFieldsAndBadgeModes() throws Exception {
        ServerConfig config = TestSupport.initializedConfig(tempDir, 9443, TestSupport.testTlsConfig())
                .withMaxSeats(10);
        PublicConfigService service = new PublicConfigService(config);

        execute(config, "INSERT INTO settings(key, value) VALUES ('payment_note', 'Pay via Vodafone')");
        execute(config, "INSERT INTO settings(key, value) VALUES ('vodafone_cash', '01011112222')");
        execute(config, "INSERT INTO settings(key, value) VALUES ('instapay', 'alice@instapay')");
        execute(config, "INSERT INTO settings(key, value) VALUES ('badge_mode', 'custom')");
        execute(config, "INSERT INTO settings(key, value) VALUES ('badge_number', '42')");

        JsonObject custom = service.getPublicConfig();
        assertEquals("Pay via Vodafone", custom.get("paymentNote").getAsString());
        assertEquals("01011112222", custom.get("vodafoneCash").getAsString());
        assertEquals("alice@instapay", custom.get("instapay").getAsString());
        assertEquals(42, custom.get("badge").getAsInt());

        execute(config, "UPDATE settings SET value='real' WHERE key='badge_mode'");
        insertRegistration(config, "pending", "leader@example.com", 2);
        JsonObject real = service.getPublicConfig();
        assertEquals(8, real.get("badge").getAsInt());
        assertFalse(real.get("closed").getAsBoolean());

        execute(config, "UPDATE settings SET value='hidden' WHERE key='badge_mode'");
        assertTrue(service.getPublicConfig().get("badge").isJsonNull());

        execute(config, "UPDATE settings SET value='unexpected' WHERE key='badge_mode'");
        assertTrue(service.getPublicConfig().get("badge").isJsonNull());

        execute(config, "UPDATE settings SET value='custom' WHERE key='badge_mode'");
        execute(config, "UPDATE settings SET value='' WHERE key='badge_number'");
        assertEquals(0, service.getPublicConfig().get("badge").getAsInt());

        execute(config, "UPDATE settings SET value='not-a-number' WHERE key='badge_number'");
        assertEquals(0, service.getPublicConfig().get("badge").getAsInt());

        execute(config, "UPDATE settings SET value='0' WHERE key='payment_note'");
        assertEquals("0", service.getPublicConfig().get("paymentNote").getAsString());

        execute(config, "DELETE FROM settings WHERE key='payment_note'");
        assertEquals(config.getPaymentNote(), service.getPublicConfig().get("paymentNote").getAsString());
    }

    @Test
    void closedAndRemainingSeatsCountPendingAndAcceptedNotRejected() throws Exception {
        ServerConfig config = TestSupport.initializedConfig(tempDir, 9443, TestSupport.testTlsConfig())
                .withMaxSeats(3);
        PublicConfigService service = new PublicConfigService(config);
        execute(config, "INSERT INTO settings(key, value) VALUES ('badge_mode', 'real')");

        insertRegistration(config, "pending", "pending@example.com", 1);
        insertRegistration(config, "accepted", "accepted@example.com", 1);
        insertRegistration(config, "rejected", "rejected@example.com", 1);

        JsonObject oneLeft = service.getPublicConfig();
        assertFalse(oneLeft.get("closed").getAsBoolean());
        assertEquals(1, oneLeft.get("badge").getAsInt());

        insertRegistration(config, "pending", "third@example.com", 1);
        JsonObject full = service.getPublicConfig();
        assertTrue(full.get("closed").getAsBoolean());
        assertEquals(0, full.get("badge").getAsInt());
    }

    private static void execute(ServerConfig config, String sql) throws Exception {
        try (Connection connection = Database.openExisting(config.getDatabasePath());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static void insertRegistration(ServerConfig config, String status, String email, int seats)
            throws Exception {
        try (Connection connection = Database.openExisting(config.getDatabasePath())) {
            long regId;
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO registrations(name, phone, email, status, payment_file) VALUES (?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                statement.setString(1, "Test Person");
                statement.setString(2, "01012345678");
                statement.setString(3, email);
                statement.setString(4, status);
                statement.setString(5, "test.jpg");
                statement.executeUpdate();
                try (var keys = statement.getGeneratedKeys()) {
                    keys.next();
                    regId = keys.getLong(1);
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO attendees(reg_id, name, email, is_leader, token) VALUES (?,?,?,?,?)")) {
                for (int i = 0; i < seats; i++) {
                    statement.setLong(1, regId);
                    statement.setString(2, "Person " + i);
                    statement.setString(3, i == 0 ? email : "seat" + regId + "-" + i + "@example.com");
                    statement.setInt(4, i == 0 ? 1 : 0);
                    statement.setString(5, "token-" + regId + "-" + i);
                    statement.executeUpdate();
                }
            }
        }
    }
}
