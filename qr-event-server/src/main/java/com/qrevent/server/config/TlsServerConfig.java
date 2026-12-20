package com.qrevent.server.config;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * TLS server settings for the future TLS-wrapped TCP listener.
 *
 * <p>Phase 1 defines and validates configuration only; no TLS socket is
 * opened yet. Passwords are never included in {@link #toString()}.</p>
 */
public final class TlsServerConfig {

    public static final String DEFAULT_KEYSTORE_PATH = "certs/server-keystore.p12";
    public static final String DEFAULT_KEY_ALIAS = "qrevent-server";
    public static final List<String> DEFAULT_PROTOCOLS = List.of("TLSv1.3", "TLSv1.2");

    private static final Set<String> ALLOWED_PROTOCOLS = Set.of("TLSv1.3", "TLSv1.2");

    private final Path keystorePath;
    private final char[] keystorePassword;
    private final String keyAlias;
    private final List<String> enabledProtocols;

    public TlsServerConfig(Path keystorePath, char[] keystorePassword, String keyAlias, List<String> enabledProtocols) {
        this.keystorePath = Objects.requireNonNull(keystorePath, "keystorePath");
        if (keystorePath.toString().isBlank()) {
            throw new IllegalArgumentException("tls.keystore.path must not be blank");
        }
        this.keystorePassword = keystorePassword == null ? new char[0] : keystorePassword.clone();
        if (keyAlias == null || keyAlias.isBlank()) {
            throw new IllegalArgumentException("tls.key.alias must not be blank");
        }
        this.keyAlias = keyAlias.trim();
        if (enabledProtocols == null || enabledProtocols.isEmpty()) {
            throw new IllegalArgumentException("tls.protocols must contain at least one protocol");
        }
        LinkedHashSet<String> protocols = new LinkedHashSet<>();
        for (String protocol : enabledProtocols) {
            if (protocol == null || !ALLOWED_PROTOCOLS.contains(protocol)) {
                throw new IllegalArgumentException("Unsupported TLS protocol '" + protocol
                        + "'. Allowed values: " + ALLOWED_PROTOCOLS);
            }
            protocols.add(protocol);
        }
        this.enabledProtocols = List.copyOf(protocols);
    }

    public Path getKeystorePath() {
        return keystorePath;
    }

    public char[] getKeystorePassword() {
        return keystorePassword.clone();
    }

    public boolean hasKeystorePassword() {
        return keystorePassword.length > 0;
    }

    public String getKeyAlias() {
        return keyAlias;
    }

    public List<String> getEnabledProtocols() {
        return enabledProtocols;
    }

    @Override
    public String toString() {
        return "TlsServerConfig{"
                + "keystorePath=" + keystorePath
                + ", keystorePassword=" + (hasKeystorePassword() ? "***" : "<not set>")
                + ", keyAlias='" + keyAlias + '\''
                + ", enabledProtocols=" + enabledProtocols
                + '}';
    }
}
