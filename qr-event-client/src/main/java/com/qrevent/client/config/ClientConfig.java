package com.qrevent.client.config;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * Immutable client configuration loaded from an optional properties file.
 */
public final class ClientConfig {

    public static final Path DEFAULT_CONFIG_PATH = Path.of("config", "client.properties");
    public static final String DEFAULT_SERVER_HOST = "localhost";
    public static final int DEFAULT_SERVER_PORT = 9000;
    public static final String DEFAULT_LANGUAGE = "en";

    private static final List<String> SUPPORTED_LANGUAGES = List.of("en", "ar");

    private final String serverHost;
    private final int serverPort;
    private final TlsClientConfig tls;
    private final String language;

    public ClientConfig(String serverHost, int serverPort, TlsClientConfig tls, String language) {
        if (serverHost == null || serverHost.isBlank()) {
            throw new IllegalArgumentException("server.host must not be blank");
        }
        if (serverPort < 1 || serverPort > 65535) {
            throw new IllegalArgumentException("server.port must be between 1 and 65535, got " + serverPort);
        }
        Objects.requireNonNull(tls, "tls");
        if (language == null || language.isBlank()) {
            throw new IllegalArgumentException("language must not be blank");
        }
        String normalizedLanguage = language.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_LANGUAGES.contains(normalizedLanguage)) {
            throw new IllegalArgumentException("Unsupported language '" + language
                    + "'. Supported values: " + SUPPORTED_LANGUAGES);
        }

        this.serverHost = serverHost.trim();
        this.serverPort = serverPort;
        this.tls = tls;
        this.language = normalizedLanguage;
    }

    public static ClientConfig defaults() {
        return new ClientConfig(
                DEFAULT_SERVER_HOST,
                DEFAULT_SERVER_PORT,
                new TlsClientConfig(
                        Path.of(TlsClientConfig.DEFAULT_TRUSTSTORE_PATH),
                        new char[0],
                        TlsClientConfig.DEFAULT_PROTOCOLS),
                DEFAULT_LANGUAGE);
    }

    public static ClientConfig load(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        if (!Files.isRegularFile(configFile)) {
            throw new IOException("Client configuration file not found: " + configFile);
        }
        Properties properties = new Properties();
        try (BufferedReader reader = Files.newBufferedReader(configFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return fromProperties(properties);
    }

    public static ClientConfig loadOrDefault(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        if (Files.exists(configFile)) {
            return load(configFile);
        }
        return defaults();
    }

    private static ClientConfig fromProperties(Properties properties) {
        String host = valueOrDefault(properties, "server.host", DEFAULT_SERVER_HOST);
        int port = parsePort(properties.getProperty("server.port"), DEFAULT_SERVER_PORT);

        Path truststorePath = Path.of(valueOrDefault(properties, "tls.truststore.path",
                TlsClientConfig.DEFAULT_TRUSTSTORE_PATH));
        char[] truststorePassword = properties.getProperty("tls.truststore.password", "").toCharArray();
        List<String> protocols = parseProtocols(valueOrDefault(properties, "tls.protocols", "TLSv1.3,TLSv1.2"));
        TlsClientConfig tls = new TlsClientConfig(truststorePath, truststorePassword, protocols);

        String language = valueOrDefault(properties, "language", DEFAULT_LANGUAGE);
        return new ClientConfig(host, port, tls, language);
    }

    private static String valueOrDefault(Properties properties, String key, String defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return value.trim();
    }

    private static int parsePort(String value, int defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("server.port must be an integer, got: " + value, e);
        }
    }

    private static List<String> parseProtocols(String value) {
        List<String> protocols = new ArrayList<>();
        for (String part : value.split(",")) {
            String protocol = part.trim();
            if (!protocol.isEmpty()) {
                protocols.add(protocol);
            }
        }
        return protocols;
    }

    public String getServerHost() {
        return serverHost;
    }

    public int getServerPort() {
        return serverPort;
    }

    public TlsClientConfig getTls() {
        return tls;
    }

    public String getLanguage() {
        return language;
    }

    @Override
    public String toString() {
        return "ClientConfig{"
                + "serverHost='" + serverHost + '\''
                + ", serverPort=" + serverPort
                + ", tls=" + tls
                + ", language='" + language + '\''
                + '}';
    }
}
