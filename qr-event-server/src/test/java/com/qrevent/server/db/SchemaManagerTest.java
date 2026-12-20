package com.qrevent.server.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void initializesNewDatabaseWithExpectedTablesIndexesAndVersion() throws Exception {
        Path databasePath = tempDir.resolve("isolated").resolve("java-event.db");

        SchemaManager.initializeNewDatabase(databasePath);

        assertTrue(Files.isRegularFile(databasePath));
        try (Connection connection = Database.open(databasePath)) {
            assertEquals(
                    List.of("announcements", "attendees", "registrations", "schema_version", "settings", "volunteers"),
                    queryStrings(connection,
                            "SELECT name FROM sqlite_master WHERE type='table' "
                                    + "AND name NOT LIKE 'sqlite_%' ORDER BY name"));

            assertEquals(
                    List.of("idx_ann_created_at", "idx_att_reg_id", "idx_att_scanned_by", "idx_att_token",
                            "idx_att_used", "idx_reg_id", "idx_reg_status", "idx_vol_active", "idx_vol_token"),
                    queryStrings(connection,
                            "SELECT name FROM sqlite_master WHERE type='index' "
                                    + "AND sql IS NOT NULL ORDER BY name"));

            assertEquals(List.of("id", "name", "phone", "email", "status", "payment_file", "note",
                            "created_at", "decided_at"),
                    columnNames(connection, "registrations"));
            assertEquals(List.of("id", "reg_id", "name", "email", "is_leader", "token", "email_sent",
                            "used", "used_at", "scanned_by"),
                    columnNames(connection, "attendees"));
            assertEquals(List.of("id", "name", "token", "active", "last_seen", "created_at"),
                    columnNames(connection, "volunteers"));
            assertEquals(List.of("key", "value"), columnNames(connection, "settings"));
            assertEquals(List.of("id", "title", "body", "severity", "created_by", "created_at"),
                    columnNames(connection, "announcements"));

            assertEquals(List.of("1"), queryStrings(connection, "SELECT version FROM schema_version"));
            assertEquals("wal", querySingleString(connection, "PRAGMA journal_mode"));
            assertEquals("1", querySingleString(connection, "PRAGMA foreign_keys"));
        }
    }

    @Test
    void refusesToInitializeOverAnExistingDatabase() throws Exception {
        Path databasePath = tempDir.resolve("existing.db");
        SchemaManager.initializeNewDatabase(databasePath);
        byte[] before = Files.readAllBytes(databasePath);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SchemaManager.initializeNewDatabase(databasePath));

        assertTrue(ex.getMessage().contains("already exists"));
        assertArrayEquals(before, Files.readAllBytes(databasePath));
    }

    @Test
    void refusesToOverwriteExistingNonDatabaseFile() throws Exception {
        Path existing = tempDir.resolve("notes.txt");
        Files.writeString(existing, "do not overwrite");

        assertThrows(IllegalStateException.class, () -> SchemaManager.initializeNewDatabase(existing));
        assertEquals("do not overwrite", Files.readString(existing));
    }

    @Test
    void createsMissingParentDirectoriesForNewDatabase() throws Exception {
        Path databasePath = tempDir.resolve("a").resolve("b").resolve("new-java.db");
        assertFalse(Files.exists(databasePath.getParent()));

        SchemaManager.initializeNewDatabase(databasePath);

        assertTrue(Files.isRegularFile(databasePath));
    }

    private static List<String> columnNames(Connection connection, String table) throws Exception {
        return queryStrings(connection, "PRAGMA table_info(" + table + ")", 2);
    }

    private static List<String> queryStrings(Connection connection, String sql) throws Exception {
        return queryStrings(connection, sql, 1);
    }

    private static List<String> queryStrings(Connection connection, String sql, int columnIndex) throws Exception {
        List<String> values = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) {
                values.add(resultSet.getString(columnIndex));
            }
        }
        return values;
    }

    private static String querySingleString(Connection connection, String sql) throws Exception {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            assertTrue(resultSet.next(), "Expected one row from: " + sql);
            return resultSet.getString(1).toLowerCase();
        }
    }
}
