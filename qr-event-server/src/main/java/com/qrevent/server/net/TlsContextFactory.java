package com.qrevent.server.net;

import com.qrevent.server.config.TlsServerConfig;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.Collections;
import java.util.Objects;

/**
 * Loads the PKCS12 server keystore and constructs a TLS server context.
 *
 * <p>The keystore must exist, be loadable with the configured password,
 * contain the configured alias as a private-key entry with a certificate
 * chain, and allow private-key recovery with that password. Passwords and key
 * material are never logged.</p>
 */
public final class TlsContextFactory {

    private TlsContextFactory() {
        // Utility class.
    }

    public static SSLContext create(TlsServerConfig tls) throws IOException, GeneralSecurityException {
        Objects.requireNonNull(tls, "tls");
        Path keystorePath = tls.getKeystorePath().toAbsolutePath().normalize();
        if (!Files.isRegularFile(keystorePath)) {
            throw new IOException("TLS keystore file not found: " + keystorePath
                    + ". Configure tls.keystore.path and create a PKCS12 keystore with a server certificate.");
        }

        char[] password = tls.getKeystorePassword();
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(keystorePath)) {
            keyStore.load(input, password);
        } catch (IOException e) {
            throw new IOException("Unable to load PKCS12 TLS keystore " + keystorePath
                    + " (check tls.keystore.password and keystore format)", e);
        }

        String alias = resolveAlias(keyStore, tls.getKeyAlias());
        if (alias == null) {
            throw new GeneralSecurityException("TLS key alias '" + tls.getKeyAlias()
                    + "' was not found in keystore " + keystorePath);
        }
        if (!keyStore.isKeyEntry(alias)) {
            throw new GeneralSecurityException("TLS alias '" + alias
                    + "' is not a private key entry in keystore " + keystorePath);
        }

        Key key;
        try {
            key = keyStore.getKey(alias, password);
        } catch (GeneralSecurityException e) {
            throw new GeneralSecurityException("Unable to recover TLS private key for alias '" + alias
                    + "' (check tls.keystore.password)", e);
        }
        if (!(key instanceof PrivateKey)) {
            throw new GeneralSecurityException("TLS alias '" + alias + "' does not contain a private key");
        }
        Certificate[] chain = keyStore.getCertificateChain(alias);
        if (chain == null || chain.length == 0) {
            throw new GeneralSecurityException("TLS alias '" + alias + "' has no certificate chain");
        }

        KeyManagerFactory keyManagerFactory =
                KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagerFactory.init(keyStore, password);
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(keyManagerFactory.getKeyManagers(), null, null);
        return sslContext;
    }

    private static String resolveAlias(KeyStore keyStore, String requestedAlias)
            throws GeneralSecurityException {
        if (keyStore.containsAlias(requestedAlias)) {
            return requestedAlias;
        }
        for (String alias : Collections.list(keyStore.aliases())) {
            if (alias.equalsIgnoreCase(requestedAlias)) {
                return alias;
            }
        }
        return null;
    }
}
