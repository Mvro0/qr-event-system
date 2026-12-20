package com.qrevent.server.net;

import com.qrevent.server.config.TlsServerConfig;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TlsContextFactoryTest {

    @TempDir
    Path tempDir;

    @Test
    void createsContextFromValidPkcs12Keystore() throws Exception {
        SSLContext context = TlsContextFactory.create(TestSupport.testTlsConfig());
        assertNotNull(context);
        assertNotNull(context.getServerSocketFactory());
        assertNotNull(context.getSocketFactory());
    }

    @Test
    void resolvesAliasCaseInsensitively() throws Exception {
        TlsServerConfig upperAlias = new TlsServerConfig(
                TestSupport.serverKeystorePath(),
                TestSupport.KEYSTORE_PASSWORD.toCharArray(),
                "QREVENT-SERVER",
                TlsServerConfig.DEFAULT_PROTOCOLS);
        assertNotNull(TlsContextFactory.create(upperAlias));
    }

    @Test
    void rejectsMissingKeystoreWithSafeMessage() {
        String secret = "do-not-leak-this-password";
        TlsServerConfig config = new TlsServerConfig(
                tempDir.resolve("missing.p12"),
                secret.toCharArray(),
                TestSupport.SERVER_ALIAS,
                TlsServerConfig.DEFAULT_PROTOCOLS);

        IOException ex = assertThrows(IOException.class, () -> TlsContextFactory.create(config));
        assertTrue(ex.getMessage().contains("not found"));
        assertFalse(ex.getMessage().contains(secret));
        assertFalse(config.toString().contains(secret));
        assertTrue(config.toString().contains("***"));
    }

    @Test
    void rejectsCorruptKeystoreWithoutLeakingPassword() throws Exception {
        Path corrupt = tempDir.resolve("corrupt.p12");
        Files.writeString(corrupt, "this is not a PKCS12 keystore");
        String secret = "another-secret-password";
        TlsServerConfig config = new TlsServerConfig(
                corrupt, secret.toCharArray(), TestSupport.SERVER_ALIAS, TlsServerConfig.DEFAULT_PROTOCOLS);

        IOException ex = assertThrows(IOException.class, () -> TlsContextFactory.create(config));
        assertTrue(ex.getMessage().contains("Unable to load PKCS12"));
        assertFalse(ex.getMessage().contains(secret));
    }

    @Test
    void rejectsWrongPasswordWithoutLeakingPassword() {
        String secret = "wrong-password-123";
        TlsServerConfig config = new TlsServerConfig(
                TestSupport.serverKeystorePath(),
                secret.toCharArray(),
                TestSupport.SERVER_ALIAS,
                TlsServerConfig.DEFAULT_PROTOCOLS);

        Exception ex = assertThrows(Exception.class, () -> TlsContextFactory.create(config));
        assertFalse(String.valueOf(ex.getMessage()).contains(secret));
        assertFalse(ex.toString().contains(secret));
    }

    @Test
    void rejectsMissingAliasAndNonPrivateKeyEntries() throws Exception {
        TlsServerConfig missingAlias = new TlsServerConfig(
                TestSupport.serverKeystorePath(),
                TestSupport.KEYSTORE_PASSWORD.toCharArray(),
                "no-such-alias",
                TlsServerConfig.DEFAULT_PROTOCOLS);
        GeneralSecurityException aliasEx = assertThrows(GeneralSecurityException.class,
                () -> TlsContextFactory.create(missingAlias));
        assertTrue(aliasEx.getMessage().contains("no-such-alias"));

        Path emptyStore = tempDir.resolve("empty.p12");
        KeyStore empty = KeyStore.getInstance("PKCS12");
        empty.load(null, null);
        try (OutputStream output = Files.newOutputStream(emptyStore)) {
            empty.store(output, TestSupport.KEYSTORE_PASSWORD.toCharArray());
        }
        TlsServerConfig emptyConfig = TestSupport.tlsConfig(emptyStore);
        GeneralSecurityException emptyEx = assertThrows(GeneralSecurityException.class,
                () -> TlsContextFactory.create(emptyConfig));
        assertTrue(emptyEx.getMessage().contains("was not found"));

        // Build a PKCS12 store containing only a trusted-certificate entry.
        Path certOnlyStore = tempDir.resolve("cert-only.p12");
        KeyStore source = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(TestSupport.serverKeystorePath())) {
            source.load(input, TestSupport.KEYSTORE_PASSWORD.toCharArray());
        }
        Certificate certificate = source.getCertificate(TestSupport.SERVER_ALIAS);
        KeyStore certOnly = KeyStore.getInstance("PKCS12");
        certOnly.load(null, null);
        certOnly.setCertificateEntry("trusted-cert", certificate);
        try (OutputStream output = Files.newOutputStream(certOnlyStore)) {
            certOnly.store(output, TestSupport.KEYSTORE_PASSWORD.toCharArray());
        }
        TlsServerConfig certOnlyConfig = new TlsServerConfig(
                certOnlyStore,
                TestSupport.KEYSTORE_PASSWORD.toCharArray(),
                "trusted-cert",
                List.of("TLSv1.3", "TLSv1.2"));
        GeneralSecurityException certEx = assertThrows(GeneralSecurityException.class,
                () -> TlsContextFactory.create(certOnlyConfig));
        assertTrue(certEx.getMessage().contains("not a private key entry"));
    }
}
