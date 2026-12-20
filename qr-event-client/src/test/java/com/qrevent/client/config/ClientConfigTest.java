package com.qrevent.client.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientConfigTest {

    @TempDir
    Path tempDir;

    @Test
    void defaultsUseTlsAndEnglish() {
        ClientConfig config = ClientConfig.defaults();

        assertEquals("localhost", config.getServerHost());
        assertEquals(9000, config.getServerPort());
        assertEquals(Path.of("certs", "client-truststore.p12"), config.getTls().getTruststorePath());
        assertEquals(List.of("TLSv1.3", "TLSv1.2"), config.getTls().getEnabledProtocols());
        assertTrue(config.getTls().isHostnameVerificationEnabled());
        assertEquals("en", config.getLanguage());
    }

    @Test
    void loadsPropertiesAndRedactsTruststorePassword() throws IOException {
        Path file = tempDir.resolve("client.properties");
        Files.writeString(file, """
                server.host=192.168.1.20
                server.port=9443
                tls.truststore.path=custom/client-truststore.p12
                tls.truststore.password=very-secret-password
                tls.protocols=TLSv1.3
                language=ar
                """);

        ClientConfig config = ClientConfig.load(file);

        assertEquals("192.168.1.20", config.getServerHost());
        assertEquals(9443, config.getServerPort());
        assertEquals(Path.of("custom", "client-truststore.p12"), config.getTls().getTruststorePath());
        assertArrayEquals("very-secret-password".toCharArray(), config.getTls().getTruststorePassword());
        assertEquals(List.of("TLSv1.3"), config.getTls().getEnabledProtocols());
        assertEquals("ar", config.getLanguage());
        assertTrue(config.getTls().isHostnameVerificationEnabled());
        assertFalse(config.toString().contains("very-secret-password"));
        assertFalse(config.getTls().toString().contains("very-secret-password"));
        assertTrue(config.getTls().toString().contains("***"));
    }

    @Test
    void rejectsInvalidPortLanguageAndTlsProtocol() throws IOException {
        Path invalidPort = tempDir.resolve("bad-port.properties");
        Files.writeString(invalidPort, "server.port=0\n");
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.load(invalidPort));

        Path invalidLanguage = tempDir.resolve("bad-language.properties");
        Files.writeString(invalidLanguage, "language=fr\n");
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.load(invalidLanguage));

        Path invalidTls = tempDir.resolve("bad-tls.properties");
        Files.writeString(invalidTls, "tls.protocols=SSLv3\n");
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.load(invalidTls));
    }

    @Test
    void loadOrDefaultReturnsDefaultsWhenFileIsMissing() throws IOException {
        ClientConfig config = ClientConfig.loadOrDefault(tempDir.resolve("missing.properties"));
        assertEquals(ClientConfig.DEFAULT_SERVER_HOST, config.getServerHost());
        assertEquals(ClientConfig.DEFAULT_SERVER_PORT, config.getServerPort());
    }

    @Test
    void loadThrowsWhenExplicitConfigFileIsMissing() {
        assertThrows(IOException.class, () -> ClientConfig.load(tempDir.resolve("missing.properties")));
    }
}
