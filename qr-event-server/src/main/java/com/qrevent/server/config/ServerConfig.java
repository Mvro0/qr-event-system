package com.qrevent.server.config;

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
 * Immutable server configuration loaded from an optional properties file.
 *
 * <p>The default database path is {@code data/event.db}. The legacy Python
 * database at {@code ./event.db} and legacy uploads directory at
 * {@code ./uploads} are explicitly rejected.</p>
 */
public final class ServerConfig {

    public static final Path DEFAULT_CONFIG_PATH = Path.of("config", "server.properties");

    public static final String DEFAULT_BIND_HOST = "0.0.0.0";
    public static final int DEFAULT_TCP_PORT = 9000;
    public static final Path DEFAULT_DATABASE_PATH = Path.of("data", "event.db");
    public static final Path DEFAULT_UPLOADS_DIR = Path.of("data", "uploads");
    public static final Path DEFAULT_LOGS_DIR = Path.of("data", "logs");
    public static final Path DEFAULT_BACKUPS_DIR = Path.of("data", "backups");
    public static final String DEFAULT_LOGGING_LEVEL = "INFO";

    public static final String DEFAULT_EVENT_NAME = "Event";
    public static final int DEFAULT_MAX_SEATS = 3000;
    public static final int DEFAULT_TICKET_PRICE = 0;
    public static final int DEFAULT_MAX_COMPANIONS = 4;
    public static final String DEFAULT_PAYMENT_NOTE = "";
    public static final String DEFAULT_VODAFONE_CASH = "";
    public static final String DEFAULT_INSTAPAY = "";

    public static final int DEFAULT_WORKER_THREADS = 8;
    public static final int DEFAULT_QUEUE_CAPACITY = 64;
    public static final int DEFAULT_BACKLOG = 64;
    public static final int DEFAULT_HANDSHAKE_TIMEOUT_SECONDS = 10;
    public static final int DEFAULT_READ_TIMEOUT_SECONDS = 30;
    public static final int DEFAULT_SHUTDOWN_GRACE_SECONDS = 5;

    public static final int DEFAULT_RATE_LIMIT_MAX_ATTEMPTS = 10;
    public static final int DEFAULT_RATE_LIMIT_WINDOW_SECONDS = 3600;
    public static final boolean DEFAULT_RATE_LIMIT_EXEMPT_LOCALHOST = true;
    public static final int DEFAULT_RATE_LIMIT_MAX_TRACKED_IPS = 10000;
    public static final int DEFAULT_IMAGE_MAX_CONCURRENT = 1;

    private static final Path LEGACY_PYTHON_DATABASE =
            Path.of("event.db").toAbsolutePath().normalize();
    private static final Path LEGACY_PYTHON_UPLOADS =
            Path.of("uploads").toAbsolutePath().normalize();

    private final String bindHost;
    private final int tcpPort;
    private final Path databasePath;
    private final Path uploadsDir;
    private final Path logsDir;
    private final Path backupsDir;
    private final String loggingLevel;
    private final TlsServerConfig tls;

    private final String eventName;
    private final int maxSeats;
    private final int ticketPrice;
    private final int maxCompanions;
    private final String paymentNote;
    private final String vodafoneCash;
    private final String instapay;

    private final int workerThreads;
    private final int queueCapacity;
    private final int backlog;
    private final int handshakeTimeoutSeconds;
    private final int readTimeoutSeconds;
    private final int shutdownGraceSeconds;

    private final int rateLimitMaxAttempts;
    private final int rateLimitWindowSeconds;
    private final boolean rateLimitExemptLocalhost;
    private final int rateLimitMaxTrackedIps;
    private final int imageMaxConcurrent;

    /**
     * Backwards-compatible constructor using the default event, networking,
     * rate-limit, and image-processing settings.
     */
    public ServerConfig(String bindHost,
                        int tcpPort,
                        Path databasePath,
                        Path uploadsDir,
                        Path logsDir,
                        Path backupsDir,
                        String loggingLevel,
                        TlsServerConfig tls) {
        this(bindHost, tcpPort, databasePath, uploadsDir, logsDir, backupsDir, loggingLevel, tls,
                DEFAULT_EVENT_NAME, DEFAULT_MAX_SEATS, DEFAULT_TICKET_PRICE, DEFAULT_MAX_COMPANIONS,
                DEFAULT_PAYMENT_NOTE, DEFAULT_VODAFONE_CASH, DEFAULT_INSTAPAY,
                DEFAULT_WORKER_THREADS, DEFAULT_QUEUE_CAPACITY, DEFAULT_BACKLOG,
                DEFAULT_HANDSHAKE_TIMEOUT_SECONDS, DEFAULT_READ_TIMEOUT_SECONDS,
                DEFAULT_SHUTDOWN_GRACE_SECONDS,
                DEFAULT_RATE_LIMIT_MAX_ATTEMPTS, DEFAULT_RATE_LIMIT_WINDOW_SECONDS,
                DEFAULT_RATE_LIMIT_EXEMPT_LOCALHOST, DEFAULT_RATE_LIMIT_MAX_TRACKED_IPS,
                DEFAULT_IMAGE_MAX_CONCURRENT);
    }

    public ServerConfig(String bindHost,
                        int tcpPort,
                        Path databasePath,
                        Path uploadsDir,
                        Path logsDir,
                        Path backupsDir,
                        String loggingLevel,
                        TlsServerConfig tls,
                        String eventName,
                        int maxSeats,
                        int ticketPrice,
                        int maxCompanions,
                        String paymentNote,
                        String vodafoneCash,
                        String instapay,
                        int workerThreads,
                        int queueCapacity,
                        int backlog,
                        int handshakeTimeoutSeconds,
                        int readTimeoutSeconds,
                        int shutdownGraceSeconds,
                        int rateLimitMaxAttempts,
                        int rateLimitWindowSeconds,
                        boolean rateLimitExemptLocalhost,
                        int rateLimitMaxTrackedIps,
                        int imageMaxConcurrent) {
        if (bindHost == null || bindHost.isBlank()) {
            throw new IllegalArgumentException("server.bind.host must not be blank");
        }
        if (tcpPort < 1 || tcpPort > 65535) {
            throw new IllegalArgumentException("server.tcp.port must be between 1 and 65535, got " + tcpPort);
        }
        Objects.requireNonNull(databasePath, "databasePath");
        Objects.requireNonNull(uploadsDir, "uploadsDir");
        Objects.requireNonNull(logsDir, "logsDir");
        Objects.requireNonNull(backupsDir, "backupsDir");
        if (loggingLevel == null || loggingLevel.isBlank()) {
            throw new IllegalArgumentException("logging.level must not be blank");
        }
        Objects.requireNonNull(tls, "tls");

        Path normalizedDatabasePath = databasePath.toAbsolutePath().normalize();
        if (normalizedDatabasePath.equals(LEGACY_PYTHON_DATABASE)) {
            throw new IllegalArgumentException("Refusing to use the legacy Python database path: "
                    + LEGACY_PYTHON_DATABASE + ". Configure a separate Java database path such as data/event.db.");
        }
        Path normalizedUploadsDir = uploadsDir.toAbsolutePath().normalize();
        if (normalizedUploadsDir.equals(LEGACY_PYTHON_UPLOADS)) {
            throw new IllegalArgumentException("Refusing to use the legacy Python uploads directory: "
                    + LEGACY_PYTHON_UPLOADS + ". Configure a separate Java uploads directory such as data/uploads.");
        }

        if (eventName == null || eventName.isBlank()) {
            throw new IllegalArgumentException("event.name must not be blank");
        }
        if (maxSeats < 0) {
            throw new IllegalArgumentException("event.maxSeats must be 0 or greater, got " + maxSeats);
        }
        if (ticketPrice < 0) {
            throw new IllegalArgumentException("event.ticketPrice must be 0 or greater, got " + ticketPrice);
        }
        if (maxCompanions < 0 || maxCompanions > DEFAULT_MAX_COMPANIONS) {
            throw new IllegalArgumentException("event.maxCompanions must be between 0 and "
                    + DEFAULT_MAX_COMPANIONS + ", got " + maxCompanions);
        }
        if (paymentNote == null || vodafoneCash == null || instapay == null) {
            throw new IllegalArgumentException("Event payment settings must not be null");
        }
        if (workerThreads < 1) {
            throw new IllegalArgumentException("server.workerThreads must be at least 1, got " + workerThreads);
        }
        if (queueCapacity < 0) {
            throw new IllegalArgumentException("server.queueCapacity must be 0 or greater, got " + queueCapacity);
        }
        if (backlog < 1) {
            throw new IllegalArgumentException("server.backlog must be at least 1, got " + backlog);
        }
        if (handshakeTimeoutSeconds < 1) {
            throw new IllegalArgumentException("server.handshakeTimeoutSeconds must be at least 1, got "
                    + handshakeTimeoutSeconds);
        }
        if (readTimeoutSeconds < 1) {
            throw new IllegalArgumentException("server.readTimeoutSeconds must be at least 1, got "
                    + readTimeoutSeconds);
        }
        if (shutdownGraceSeconds < 0) {
            throw new IllegalArgumentException("server.shutdownGraceSeconds must be 0 or greater, got "
                    + shutdownGraceSeconds);
        }
        if (rateLimitMaxAttempts < 1) {
            throw new IllegalArgumentException("security.rateLimit.maxAttempts must be at least 1, got "
                    + rateLimitMaxAttempts);
        }
        if (rateLimitWindowSeconds < 1) {
            throw new IllegalArgumentException("security.rateLimit.windowSeconds must be at least 1, got "
                    + rateLimitWindowSeconds);
        }
        if (rateLimitMaxTrackedIps < 1) {
            throw new IllegalArgumentException("security.rateLimit.maxTrackedIps must be at least 1, got "
                    + rateLimitMaxTrackedIps);
        }
        if (imageMaxConcurrent < 1) {
            throw new IllegalArgumentException("image.maxConcurrent must be at least 1, got " + imageMaxConcurrent);
        }

        this.bindHost = bindHost.trim();
        this.tcpPort = tcpPort;
        this.databasePath = databasePath;
        this.uploadsDir = uploadsDir;
        this.logsDir = logsDir;
        this.backupsDir = backupsDir;
        this.loggingLevel = loggingLevel.trim().toUpperCase(Locale.ROOT);
        this.tls = tls;

        this.eventName = eventName.trim();
        this.maxSeats = maxSeats;
        this.ticketPrice = ticketPrice;
        this.maxCompanions = maxCompanions;
        this.paymentNote = paymentNote.trim();
        this.vodafoneCash = vodafoneCash.trim();
        this.instapay = instapay.trim();

        this.workerThreads = workerThreads;
        this.queueCapacity = queueCapacity;
        this.backlog = backlog;
        this.handshakeTimeoutSeconds = handshakeTimeoutSeconds;
        this.readTimeoutSeconds = readTimeoutSeconds;
        this.shutdownGraceSeconds = shutdownGraceSeconds;

        this.rateLimitMaxAttempts = rateLimitMaxAttempts;
        this.rateLimitWindowSeconds = rateLimitWindowSeconds;
        this.rateLimitExemptLocalhost = rateLimitExemptLocalhost;
        this.rateLimitMaxTrackedIps = rateLimitMaxTrackedIps;
        this.imageMaxConcurrent = imageMaxConcurrent;
    }

    public static ServerConfig defaults() {
        return new ServerConfig(
                DEFAULT_BIND_HOST,
                DEFAULT_TCP_PORT,
                DEFAULT_DATABASE_PATH,
                DEFAULT_UPLOADS_DIR,
                DEFAULT_LOGS_DIR,
                DEFAULT_BACKUPS_DIR,
                DEFAULT_LOGGING_LEVEL,
                new TlsServerConfig(
                        Path.of(TlsServerConfig.DEFAULT_KEYSTORE_PATH),
                        new char[0],
                        TlsServerConfig.DEFAULT_KEY_ALIAS,
                        TlsServerConfig.DEFAULT_PROTOCOLS));
    }

    /**
     * Loads configuration from a required properties file.
     */
    public static ServerConfig load(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        if (!Files.isRegularFile(configFile)) {
            throw new IOException("Server configuration file not found: " + configFile);
        }
        Properties properties = new Properties();
        try (BufferedReader reader = Files.newBufferedReader(configFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return fromProperties(properties);
    }

    /**
     * Loads configuration if the file exists, otherwise returns defaults.
     */
    public static ServerConfig loadOrDefault(Path configFile) throws IOException {
        Objects.requireNonNull(configFile, "configFile");
        if (Files.exists(configFile)) {
            return load(configFile);
        }
        return defaults();
    }

    private static ServerConfig fromProperties(Properties properties) {
        String bindHost = valueOrDefault(properties, "server.bind.host", DEFAULT_BIND_HOST);
        int tcpPort = parseInt(properties, "server.tcp.port", DEFAULT_TCP_PORT);

        Path databasePath = Path.of(valueOrDefault(properties, "database.path", DEFAULT_DATABASE_PATH.toString()));
        Path uploadsDir = Path.of(valueOrDefault(properties, "runtime.uploads.dir", DEFAULT_UPLOADS_DIR.toString()));
        Path logsDir = Path.of(valueOrDefault(properties, "runtime.logs.dir", DEFAULT_LOGS_DIR.toString()));
        Path backupsDir = Path.of(valueOrDefault(properties, "runtime.backups.dir", DEFAULT_BACKUPS_DIR.toString()));
        String loggingLevel = valueOrDefault(properties, "logging.level", DEFAULT_LOGGING_LEVEL);

        Path keystorePath = Path.of(valueOrDefault(properties, "tls.keystore.path",
                TlsServerConfig.DEFAULT_KEYSTORE_PATH));
        char[] keystorePassword = properties.getProperty("tls.keystore.password", "").toCharArray();
        String keyAlias = valueOrDefault(properties, "tls.key.alias", TlsServerConfig.DEFAULT_KEY_ALIAS);
        List<String> protocols = parseProtocols(valueOrDefault(properties, "tls.protocols", "TLSv1.3,TLSv1.2"));

        TlsServerConfig tls = new TlsServerConfig(keystorePath, keystorePassword, keyAlias, protocols);

        String eventName = valueOrDefault(properties, "event.name", DEFAULT_EVENT_NAME);
        int maxSeats = parseInt(properties, "event.maxSeats", DEFAULT_MAX_SEATS);
        int ticketPrice = parseInt(properties, "event.ticketPrice", DEFAULT_TICKET_PRICE);
        int maxCompanions = parseInt(properties, "event.maxCompanions", DEFAULT_MAX_COMPANIONS);
        String paymentNote = valueOrDefault(properties, "event.paymentNote", DEFAULT_PAYMENT_NOTE);
        String vodafoneCash = valueOrDefault(properties, "event.vodafoneCash", DEFAULT_VODAFONE_CASH);
        String instapay = valueOrDefault(properties, "event.instapay", DEFAULT_INSTAPAY);

        int workerThreads = parseInt(properties, "server.workerThreads", DEFAULT_WORKER_THREADS);
        int queueCapacity = parseInt(properties, "server.queueCapacity", DEFAULT_QUEUE_CAPACITY);
        int backlog = parseInt(properties, "server.backlog", DEFAULT_BACKLOG);
        int handshakeTimeoutSeconds = parseInt(properties, "server.handshakeTimeoutSeconds",
                DEFAULT_HANDSHAKE_TIMEOUT_SECONDS);
        int readTimeoutSeconds = parseInt(properties, "server.readTimeoutSeconds",
                DEFAULT_READ_TIMEOUT_SECONDS);
        int shutdownGraceSeconds = parseInt(properties, "server.shutdownGraceSeconds",
                DEFAULT_SHUTDOWN_GRACE_SECONDS);

        int rateLimitMaxAttempts = parseInt(properties, "security.rateLimit.maxAttempts",
                DEFAULT_RATE_LIMIT_MAX_ATTEMPTS);
        int rateLimitWindowSeconds = parseInt(properties, "security.rateLimit.windowSeconds",
                DEFAULT_RATE_LIMIT_WINDOW_SECONDS);
        boolean rateLimitExemptLocalhost = parseBoolean(properties, "security.rateLimit.exemptLocalhost",
                DEFAULT_RATE_LIMIT_EXEMPT_LOCALHOST);
        int rateLimitMaxTrackedIps = parseInt(properties, "security.rateLimit.maxTrackedIps",
                DEFAULT_RATE_LIMIT_MAX_TRACKED_IPS);
        int imageMaxConcurrent = parseInt(properties, "image.maxConcurrent", DEFAULT_IMAGE_MAX_CONCURRENT);

        return new ServerConfig(bindHost, tcpPort, databasePath, uploadsDir, logsDir, backupsDir, loggingLevel, tls,
                eventName, maxSeats, ticketPrice, maxCompanions, paymentNote, vodafoneCash, instapay,
                workerThreads, queueCapacity, backlog, handshakeTimeoutSeconds, readTimeoutSeconds,
                shutdownGraceSeconds, rateLimitMaxAttempts, rateLimitWindowSeconds,
                rateLimitExemptLocalhost, rateLimitMaxTrackedIps, imageMaxConcurrent);
    }

    private static String valueOrDefault(Properties properties, String key, String defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return value.trim();
    }

    private static int parseInt(Properties properties, String key, int defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer, got: " + value, e);
        }
    }

    private static boolean parseBoolean(Properties properties, String key, boolean defaultValue) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("true")) {
            return true;
        }
        if (normalized.equals("false")) {
            return false;
        }
        throw new IllegalArgumentException(key + " must be true or false, got: " + value);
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

    private ServerConfig copyWith(Path newDatabasePath,
                                  Path newUploadsDir,
                                  Integer newMaxSeats,
                                  Integer newMaxCompanions,
                                  TlsServerConfig newTls,
                                  Integer newWorkerThreads,
                                  Integer newQueueCapacity,
                                  Integer newHandshakeTimeoutSeconds,
                                  Integer newReadTimeoutSeconds,
                                  Integer newShutdownGraceSeconds,
                                  Integer newRateLimitMaxAttempts,
                                  Integer newRateLimitWindowSeconds,
                                  Boolean newRateLimitExemptLocalhost,
                                  Integer newImageMaxConcurrent,
                                  String newBindHost,
                                  Integer newTcpPort) {
        return new ServerConfig(
                newBindHost != null ? newBindHost : bindHost,
                newTcpPort != null ? newTcpPort : tcpPort,
                newDatabasePath != null ? newDatabasePath : databasePath,
                newUploadsDir != null ? newUploadsDir : uploadsDir,
                logsDir, backupsDir, loggingLevel,
                newTls != null ? newTls : tls,
                eventName,
                newMaxSeats != null ? newMaxSeats : maxSeats,
                ticketPrice,
                newMaxCompanions != null ? newMaxCompanions : maxCompanions,
                paymentNote, vodafoneCash, instapay,
                newWorkerThreads != null ? newWorkerThreads : workerThreads,
                newQueueCapacity != null ? newQueueCapacity : queueCapacity,
                backlog,
                newHandshakeTimeoutSeconds != null ? newHandshakeTimeoutSeconds : handshakeTimeoutSeconds,
                newReadTimeoutSeconds != null ? newReadTimeoutSeconds : readTimeoutSeconds,
                newShutdownGraceSeconds != null ? newShutdownGraceSeconds : shutdownGraceSeconds,
                newRateLimitMaxAttempts != null ? newRateLimitMaxAttempts : rateLimitMaxAttempts,
                newRateLimitWindowSeconds != null ? newRateLimitWindowSeconds : rateLimitWindowSeconds,
                newRateLimitExemptLocalhost != null ? newRateLimitExemptLocalhost : rateLimitExemptLocalhost,
                rateLimitMaxTrackedIps,
                newImageMaxConcurrent != null ? newImageMaxConcurrent : imageMaxConcurrent);
    }

    public ServerConfig withDatabasePath(Path newDatabasePath) {
        return copyWith(newDatabasePath, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public ServerConfig withUploadsDir(Path newUploadsDir) {
        return copyWith(null, newUploadsDir, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public ServerConfig withTls(TlsServerConfig newTls) {
        return copyWith(null, null, null, null, newTls, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public ServerConfig withBindHost(String newBindHost) {
        return copyWith(null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, newBindHost, null);
    }

    public ServerConfig withTcpPort(int newTcpPort) {
        return copyWith(null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, newTcpPort);
    }

    public ServerConfig withMaxSeats(int newMaxSeats) {
        return copyWith(null, null, newMaxSeats, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public ServerConfig withMaxCompanions(int newMaxCompanions) {
        return copyWith(null, null, null, newMaxCompanions, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public ServerConfig withNetwork(int newWorkerThreads,
                                    int newQueueCapacity,
                                    int newHandshakeTimeoutSeconds,
                                    int newReadTimeoutSeconds,
                                    int newShutdownGraceSeconds) {
        return copyWith(null, null, null, null, null, newWorkerThreads, newQueueCapacity,
                newHandshakeTimeoutSeconds, newReadTimeoutSeconds, newShutdownGraceSeconds,
                null, null, null, null, null, null);
    }

    public ServerConfig withRateLimit(int newMaxAttempts,
                                      int newWindowSeconds,
                                      boolean newExemptLocalhost) {
        return copyWith(null, null, null, null, null, null, null, null, null, null,
                newMaxAttempts, newWindowSeconds, newExemptLocalhost, null, null, null);
    }

    public ServerConfig withImageMaxConcurrent(int newImageMaxConcurrent) {
        return copyWith(null, null, null, null, null, null, null, null, null, null,
                null, null, null, newImageMaxConcurrent, null, null);
    }

    public String getBindHost() {
        return bindHost;
    }

    public int getTcpPort() {
        return tcpPort;
    }

    public Path getDatabasePath() {
        return databasePath;
    }

    public Path getUploadsDir() {
        return uploadsDir;
    }

    public Path getLogsDir() {
        return logsDir;
    }

    public Path getBackupsDir() {
        return backupsDir;
    }

    public String getLoggingLevel() {
        return loggingLevel;
    }

    public TlsServerConfig getTls() {
        return tls;
    }

    public String getEventName() {
        return eventName;
    }

    public int getMaxSeats() {
        return maxSeats;
    }

    public int getTicketPrice() {
        return ticketPrice;
    }

    public int getMaxCompanions() {
        return maxCompanions;
    }

    public String getPaymentNote() {
        return paymentNote;
    }

    public String getVodafoneCash() {
        return vodafoneCash;
    }

    public String getInstapay() {
        return instapay;
    }

    public int getWorkerThreads() {
        return workerThreads;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public int getBacklog() {
        return backlog;
    }

    public int getHandshakeTimeoutSeconds() {
        return handshakeTimeoutSeconds;
    }

    public int getReadTimeoutSeconds() {
        return readTimeoutSeconds;
    }

    public int getShutdownGraceSeconds() {
        return shutdownGraceSeconds;
    }

    public int getRateLimitMaxAttempts() {
        return rateLimitMaxAttempts;
    }

    public int getRateLimitWindowSeconds() {
        return rateLimitWindowSeconds;
    }

    public boolean isRateLimitExemptLocalhost() {
        return rateLimitExemptLocalhost;
    }

    public int getRateLimitMaxTrackedIps() {
        return rateLimitMaxTrackedIps;
    }

    public int getImageMaxConcurrent() {
        return imageMaxConcurrent;
    }

    @Override
    public String toString() {
        return "ServerConfig{"
                + "bindHost='" + bindHost + '\''
                + ", tcpPort=" + tcpPort
                + ", databasePath=" + databasePath
                + ", uploadsDir=" + uploadsDir
                + ", logsDir=" + logsDir
                + ", backupsDir=" + backupsDir
                + ", loggingLevel='" + loggingLevel + '\''
                + ", tls=" + tls
                + ", eventName='" + eventName + '\''
                + ", maxSeats=" + maxSeats
                + ", ticketPrice=" + ticketPrice
                + ", maxCompanions=" + maxCompanions
                + ", workerThreads=" + workerThreads
                + ", queueCapacity=" + queueCapacity
                + ", backlog=" + backlog
                + ", handshakeTimeoutSeconds=" + handshakeTimeoutSeconds
                + ", readTimeoutSeconds=" + readTimeoutSeconds
                + ", shutdownGraceSeconds=" + shutdownGraceSeconds
                + ", rateLimitMaxAttempts=" + rateLimitMaxAttempts
                + ", rateLimitWindowSeconds=" + rateLimitWindowSeconds
                + ", rateLimitExemptLocalhost=" + rateLimitExemptLocalhost
                + ", rateLimitMaxTrackedIps=" + rateLimitMaxTrackedIps
                + ", imageMaxConcurrent=" + imageMaxConcurrent
                + '}';
    }
}
