package com.qrevent.client.config;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * TLS client settings for the future TLS-wrapped TCP connection.
 *
 * <p>Phase 1 defines and validates configuration only; no TLS socket is
 * opened yet. Hostname/IP verification is always required and cannot be
 * disabled. Passwords are never included in {@link #toString()}.</p>
 */
public final class TlsClientConfig {

    public static final String DEFAULT_TRUSTSTORE_PATH = "certs/client-truststore.p12";
    public static final List<String> DEFAULT_PROTOCOLS = List.of("TLSv1.3", "TLSv1.2");

    private static final Set<String> ALLOWED_PROTOCOLS = Set.of("TLSv1.3", "TLSv1.2");

    private final Path truststorePath;
    private final char[] truststorePassword;
    private final List<String> enabledProtocols;

    public TlsClientConfig(Path truststorePath, char[] truststorePassword, List<String> enabledProtocols) {
        this.truststorePath = Objects.requireNonNull(truststorePath, "truststorePath");
        if (truststorePath.toString().isBlank()) {
            throw new IllegalArgumentException("tls.truststore.path must not be blank");
        }
        this.truststorePassword = truststorePassword == null ? new char[0] : truststorePassword.clone();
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

    public Path getTruststorePath() {
        return truststorePath;
    }

    public char[] getTruststorePassword() {
        return truststorePassword.clone();
    }

    public boolean hasTruststorePassword() {
        return truststorePassword.length > 0;
    }

    public List<String> getEnabledProtocols() {
        return enabledProtocols;
    }

    /**
     * Hostname/IP verification is mandatory in this application.
     */
    public boolean isHostnameVerificationEnabled() {
        return true;
    }

    @Override
    public String toString() {
        return "TlsClientConfig{"
                + "truststorePath=" + truststorePath
                + ", truststorePassword=" + (hasTruststorePassword() ? "***" : "<not set>")
                + ", enabledProtocols=" + enabledProtocols
                + ", hostnameVerificationEnabled=true"
                + '}';
    }
}
