package com.qrevent.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerConfigTest {

    @TempDir
    Path tempDir;

    @Test
    void defaultsUseSeparateJavaDatabaseNotLegacyPythonDatabase() {
        ServerConfig config = ServerConfig.defaults();

        assertEquals(Path.of("data", "event.db"), config.getDatabasePath());
        assertEquals(9000, config.getTcpPort());
        assertEquals("0.0.0.0", config.getBindHost());
        assertEquals(java.util.List.of("TLSv1.3", "TLSv1.2"), config.getTls().getEnabledProtocols());
        assertFalse(config.getDatabasePath().toAbsolutePath().normalize()
                .equals(Path.of("event.db").toAbsolutePath().normalize()));
    }

    @Test
    void loadsConfigurationFromPropertiesFileAndRedactsPassword() throws IOException {
        Path file = tempDir.resolve("server.properties");
        Files.writeString(file, """
                server.bind.host=127.0.0.1
                server.tcp.port=9443
                database.path=custom/java-event.db
                runtime.uploads.dir=custom/uploads
                runtime.logs.dir=custom/logs
                runtime.backups.dir=custom/backups
                logging.level=FINE
                tls.keystore.path=custom/server.p12
                tls.keystore.password=top-secret-password
                tls.key.alias=my-alias
                tls.protocols=TLSv1.3
                """);

        ServerConfig config = ServerConfig.load(file);

        assertEquals("127.0.0.1", config.getBindHost());
        assertEquals(9443, config.getTcpPort());
        assertEquals(Path.of("custom", "java-event.db"), config.getDatabasePath());
        assertEquals(Path.of("custom", "uploads"), config.getUploadsDir());
        assertEquals(Path.of("custom", "logs"), config.getLogsDir());
        assertEquals(Path.of("custom", "backups"), config.getBackupsDir());
        assertEquals("FINE", config.getLoggingLevel());
        assertEquals(Path.of("custom", "server.p12"), config.getTls().getKeystorePath());
        assertEquals("my-alias", config.getTls().getKeyAlias());
        assertEquals(java.util.List.of("TLSv1.3"), config.getTls().getEnabledProtocols());
        assertArrayEquals("top-secret-password".toCharArray(), config.getTls().getKeystorePassword());
        assertFalse(config.toString().contains("top-secret-password"));
        assertFalse(config.getTls().toString().contains("top-secret-password"));
        assertTrue(config.getTls().toString().contains("***"));
    }

    @Test
    void rejectsLegacyPythonDatabasePath() {
        ServerConfig config = ServerConfig.defaults();
        Path legacyPath = Path.of("event.db");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> config.withDatabasePath(legacyPath));

        assertTrue(ex.getMessage().contains("legacy Python database"));
    }

    @Test
    void rejectsInvalidPortAndInsecureTlsProtocol() throws IOException {
        Path invalidPort = tempDir.resolve("bad-port.properties");
        Files.writeString(invalidPort, "server.tcp.port=70000\n");
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.load(invalidPort));

        Path invalidTls = tempDir.resolve("bad-tls.properties");
        Files.writeString(invalidTls, "tls.protocols=TLSv1\n");
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.load(invalidTls));
    }

    @Test
    void loadOrDefaultReturnsDefaultsWhenFileIsMissing() throws IOException {
        ServerConfig config = ServerConfig.loadOrDefault(tempDir.resolve("missing.properties"));
        assertEquals(ServerConfig.DEFAULT_DATABASE_PATH, config.getDatabasePath());
        assertEquals(ServerConfig.DEFAULT_TCP_PORT, config.getTcpPort());
    }

    @Test
    void loadThrowsWhenExplicitConfigFileIsMissing() {
        assertThrows(IOException.class, () -> ServerConfig.load(tempDir.resolve("missing.properties")));
    }

    @Test
    void withDatabasePathPreservesOtherSettings() throws IOException {
        Path file = tempDir.resolve("server.properties");
        Files.writeString(file, """
                server.tcp.port=9555
                logging.level=WARNING
                """);
        ServerConfig original = ServerConfig.load(file);
        ServerConfig updated = original.withDatabasePath(Path.of("custom", "other.db"));

        assertEquals(Path.of("custom", "other.db"), updated.getDatabasePath());
        assertEquals(9555, updated.getTcpPort());
        assertEquals("WARNING", updated.getLoggingLevel());
        assertEquals(Path.of("data", "event.db"), original.getDatabasePath());
    }
}
