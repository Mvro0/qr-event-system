package com.qrevent.server;

import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.config.TlsServerConfig;
import com.qrevent.server.db.Database;
import com.qrevent.server.db.SchemaManager;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartupValidationTest {

    @TempDir
    Path tempDir;

    @Test
    void validationAcceptsFreshlyInitializedDatabaseWithoutModifyingIt() throws Exception {
        Path databasePath = tempDir.resolve("data").resolve("event.db");
        SchemaManager.initializeNewDatabase(databasePath);
        Map<String, byte[]> before = snapshotDirectory(databasePath.getParent());

        SchemaManager.validateExistingDatabase(databasePath);

        assertEquals(before.keySet(), snapshotDirectory(databasePath.getParent()).keySet());
        for (Map.Entry<String, byte[]> entry : before.entrySet()) {
            assertArrayEquals(entry.getValue(),
                    snapshotDirectory(databasePath.getParent()).get(entry.getKey()),
                    "Database files must not be modified by validation: " + entry.getKey());
        }
    }

    @Test
    void validationRejectsMissingFileWithoutCreatingItOrSidecars() {
        Path databasePath = tempDir.resolve("does-not-exist.db");

        SQLException ex = assertThrows(SQLException.class,
                () -> SchemaManager.validateExistingDatabase(databasePath));

        assertTrue(ex.getMessage().contains("not found"));
        assertTrue(ex.getMessage().contains("--init-db"));
        assertFalse(Files.exists(databasePath));
        assertFalse(Files.exists(tempDir.resolve("does-not-exist.db-wal")));
        assertFalse(Files.exists(tempDir.resolve("does-not-exist.db-shm")));
    }

    @Test
    void validationRejectsEmptyAndRandomFilesWithoutModifyingThem() throws Exception {
        Path empty = tempDir.resolve("empty.db");
        Files.write(empty, new byte[0]);
        assertThrows(SQLException.class, () -> SchemaManager.validateExistingDatabase(empty));
        assertEquals(0, Files.size(empty));

        Path random = tempDir.resolve("random.db");
        byte[] randomBytes = "this is definitely not a sqlite database".getBytes(StandardCharsets.UTF_8);
        Files.write(random, randomBytes);
        assertThrows(SQLException.class, () -> SchemaManager.validateExistingDatabase(random));
        assertArrayEquals(randomBytes, Files.readAllBytes(random));
        assertFalse(Files.exists(tempDir.resolve("random.db-wal")));
        assertFalse(Files.exists(tempDir.resolve("random.db-shm")));
    }

    @Test
    void validationRejectsMissingTableColumnIndexAndVersionWithoutMigrating() throws Exception {
        Path missingTable = initializedDatabase("missing-table");
        execute(missingTable, "DROP TABLE announcements");
        SQLException tableEx = assertThrows(SQLException.class,
                () -> SchemaManager.validateExistingDatabase(missingTable));
        assertTrue(tableEx.getMessage().contains("missing table"));
        assertTrue(tableEx.getMessage().contains("announcements"));
        assertEquals(0, scalar(missingTable,
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='announcements'"));

        Path missingColumn = initializedDatabase("missing-column");
        execute(missingColumn, "ALTER TABLE registrations DROP COLUMN note");
        SQLException columnEx = assertThrows(SQLException.class,
                () -> SchemaManager.validateExistingDatabase(missingColumn));
        assertTrue(columnEx.getMessage().contains("missing column"));
        assertTrue(columnEx.getMessage().contains("note"));
        assertEquals(0, scalar(missingColumn,
                "SELECT COUNT(*) FROM pragma_table_info('registrations') WHERE name='note'"));

        Path missingIndex = initializedDatabase("missing-index");
        execute(missingIndex, "DROP INDEX idx_att_token");
        SQLException indexEx = assertThrows(SQLException.class,
                () -> SchemaManager.validateExistingDatabase(missingIndex));
        assertTrue(indexEx.getMessage().contains("missing index"));
        assertTrue(indexEx.getMessage().contains("idx_att_token"));
        assertEquals(0, scalar(missingIndex,
                "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='idx_att_token'"));

        Path wrongVersion = initializedDatabase("wrong-version");
        execute(wrongVersion, "UPDATE schema_version SET version = 99");
        SQLException versionEx = assertThrows(SQLException.class,
                () -> SchemaManager.validateExistingDatabase(wrongVersion));
        assertTrue(versionEx.getMessage().contains("schema version"));
        assertEquals(99, scalar(wrongVersion, "SELECT version FROM schema_version"));

        Path noVersion = initializedDatabase("no-version");
        execute(noVersion, "DELETE FROM schema_version");
        SQLException noVersionEx = assertThrows(SQLException.class,
                () -> SchemaManager.validateExistingDatabase(noVersion));
        assertTrue(noVersionEx.getMessage().contains("schema version"));
        assertEquals(0, scalar(noVersion, "SELECT COUNT(*) FROM schema_version"));
    }

    @Test
    void runtimeStartFailsBeforeBindingWhenDatabaseMissingOrInvalidOrTlsMissing() throws Exception {
        int port = TestSupport.freePort();
        ServerConfig missingDb = TestSupport.baseConfig(tempDir.resolve("missing-db"), port,
                TestSupport.testTlsConfig());
        Exception missingEx = assertThrows(Exception.class, () -> ServerRuntime.start(missingDb));
        assertTrue(missingEx.getMessage().contains("not found"));
        assertFalse(Files.exists(missingDb.getDatabasePath()));
        assertFalse(Files.exists(missingDb.getUploadsDir()));

        ServerConfig invalidDb = TestSupport.baseConfig(tempDir.resolve("invalid-db"), port,
                TestSupport.testTlsConfig());
        Files.createDirectories(invalidDb.getDatabasePath().getParent());
        Files.writeString(invalidDb.getDatabasePath(), "not a database");
        Exception invalidEx = assertThrows(Exception.class, () -> ServerRuntime.start(invalidDb));
        assertTrue(invalidEx instanceof SQLException || invalidEx.getMessage() != null);
        assertFalse(Files.exists(invalidDb.getUploadsDir()));

        ServerConfig missingKeystore = TestSupport.initializedConfig(tempDir.resolve("missing-tls"), port,
                TestSupport.tlsConfig(tempDir.resolve("absent-keystore.p12")));
        Exception tlsEx = assertThrows(Exception.class, () -> ServerRuntime.start(missingKeystore));
        assertTrue(tlsEx.getMessage().contains("keystore"));
        assertFalse(Files.exists(missingKeystore.getUploadsDir()));

        TlsServerConfig wrongPassword = new TlsServerConfig(
                TestSupport.serverKeystorePath(), "wrong-password".toCharArray(),
                TestSupport.SERVER_ALIAS, TlsServerConfig.DEFAULT_PROTOCOLS);
        ServerConfig wrongPasswordConfig = TestSupport.initializedConfig(tempDir.resolve("bad-password"), port,
                wrongPassword);
        Exception passwordEx = assertThrows(Exception.class, () -> ServerRuntime.start(wrongPasswordConfig));
        assertTrue(passwordEx.getMessage().toLowerCase().contains("keystore"));
        assertFalse(passwordEx.getMessage().contains("wrong-password"));
    }

    @Test
    void serverMainFailsFastOnInvalidSchemaAndMissingKeystoreWithSafeMessages() throws Exception {
        Path invalidDb = tempDir.resolve("invalid-main.db");
        Files.writeString(invalidDb, "not a sqlite file");
        CapturedOutput invalid = new CapturedOutput();
        int invalidCode = ServerMain.run(new String[]{"--db", invalidDb.toString()}, invalid.out, invalid.err);
        assertEquals(1, invalidCode);
        assertTrue(invalid.errText().contains("not a database")
                || invalid.errText().contains("Server command failed"));
        assertEquals("not a sqlite file", Files.readString(invalidDb));

        Path validDb = tempDir.resolve("valid-main.db");
        SchemaManager.initializeNewDatabase(validDb);
        Path properties = tempDir.resolve("server-bad-tls.properties");
        Files.writeString(properties, String.join("\n",
                "database.path=" + validDb.toString().replace("\\", "/"),
                "runtime.uploads.dir=" + tempDir.resolve("uploads").toString().replace("\\", "/"),
                "tls.keystore.path=" + tempDir.resolve("no-such-keystore.p12").toString().replace("\\", "/"),
                "tls.keystore.password=super-secret-value",
                "server.tcp.port=" + TestSupport.freePort()));
        CapturedOutput tls = new CapturedOutput();
        int tlsCode = ServerMain.run(new String[]{"--config", properties.toString()}, tls.out, tls.err);
        assertEquals(1, tlsCode);
        assertTrue(tls.errText().contains("Server command failed"));
        assertFalse(tls.errText().contains("super-secret-value"));
        assertFalse(tls.outText().contains("listening"));
    }

    private Path initializedDatabase(String name) throws Exception {
        Path databasePath = tempDir.resolve(name).resolve("event.db");
        SchemaManager.initializeNewDatabase(databasePath);
        return databasePath;
    }

    private static void execute(Path databasePath, String sql) throws Exception {
        try (Connection connection = Database.openExisting(databasePath);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static int scalar(Path databasePath, String sql) throws Exception {
        try (Connection connection = Database.openExisting(databasePath);
             Statement statement = connection.createStatement();
             var resultSet = statement.executeQuery(sql)) {
            assertTrue(resultSet.next());
            return resultSet.getInt(1);
        }
    }

    private static Map<String, byte[]> snapshotDirectory(Path directory) throws Exception {
        Map<String, byte[]> snapshot = new TreeMap<>();
        if (!Files.isDirectory(directory)) {
            return snapshot;
        }
        List<Path> paths;
        try (Stream<Path> stream = Files.list(directory)) {
            paths = stream.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path path : paths) {
            snapshot.put(path.getFileName().toString(), Files.readAllBytes(path));
        }
        return snapshot;
    }

    private static final class CapturedOutput {
        private final java.io.ByteArrayOutputStream outBytes = new java.io.ByteArrayOutputStream();
        private final java.io.ByteArrayOutputStream errBytes = new java.io.ByteArrayOutputStream();
        final java.io.PrintStream out = new java.io.PrintStream(outBytes, true, StandardCharsets.UTF_8);
        final java.io.PrintStream err = new java.io.PrintStream(errBytes, true, StandardCharsets.UTF_8);

        String outText() {
            return outBytes.toString(StandardCharsets.UTF_8);
        }

        String errText() {
            return errBytes.toString(StandardCharsets.UTF_8);
        }
    }
}
