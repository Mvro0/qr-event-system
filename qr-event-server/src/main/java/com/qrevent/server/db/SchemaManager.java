package com.qrevent.server.db;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Initializes a brand-new Java SQLite database using versioned SQL migrations.
 *
 * <p>This class never opens, copies, migrates, or modifies the legacy Python
 * database. It refuses to operate when the target database file already
 * exists.</p>
 */
public final class SchemaManager {

    private static final List<Migration> MIGRATIONS = List.of(
            new Migration(1, "db/migration/V1__init.sql")
    );

    private static final Map<String, List<String>> REQUIRED_COLUMNS = Map.of(
            "schema_version", List.of("version", "applied_at"),
            "registrations", List.of("id", "name", "phone", "email", "status", "payment_file",
                    "note", "created_at", "decided_at"),
            "attendees", List.of("id", "reg_id", "name", "email", "is_leader", "token",
                    "email_sent", "used", "used_at", "scanned_by"),
            "volunteers", List.of("id", "name", "token", "active", "last_seen", "created_at"),
            "settings", List.of("key", "value"),
            "announcements", List.of("id", "title", "body", "severity", "created_by", "created_at")
    );

    private static final List<String> REQUIRED_INDEXES = List.of(
            "idx_att_token", "idx_att_reg_id", "idx_att_used", "idx_att_scanned_by",
            "idx_reg_status", "idx_reg_id", "idx_vol_token", "idx_vol_active", "idx_ann_created_at"
    );

    private SchemaManager() {
        // Utility class.
    }

    /**
     * Returns the latest schema version known to this build.
     */
    public static int latestVersion() {
        return MIGRATIONS.get(MIGRATIONS.size() - 1).version();
    }

    /**
     * Creates a new, empty Java database at the given path and applies all
     * embedded migrations.
     *
     * @throws IllegalStateException if the target database file or one of its
     *                               SQLite sidecar files already exists
     * @throws IOException           if migration resources cannot be read or
     *                               parent directories cannot be created
     * @throws SQLException          if database initialization fails
     */
    public static void initializeNewDatabase(Path databasePath) throws IOException, SQLException {
        Objects.requireNonNull(databasePath, "databasePath");
        Path normalized = databasePath.toAbsolutePath().normalize();

        if (hasDatabaseFiles(normalized)) {
            throw new IllegalStateException("Refusing to initialize database because the target already exists: "
                    + normalized);
        }

        Path parent = normalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        boolean initialized = false;
        try {
            try (Connection connection = Database.open(normalized)) {
                connection.setAutoCommit(false);
                try {
                    createSchemaVersionTable(connection);
                    for (Migration migration : MIGRATIONS) {
                        applyMigration(connection, migration);
                    }
                    connection.commit();
                    initialized = true;
                } catch (SQLException | IOException | RuntimeException e) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackError) {
                        e.addSuppressed(rollbackError);
                    }
                    throw e;
                }
            }
        } finally {
            if (!initialized) {
                deleteCreatedDatabaseFiles(normalized);
            }
        }
    }

    /**
     * Validates that an existing Java database has every required table,
     * column, index, and the latest schema version. This method never creates
     * or migrates a database.
     *
     * @throws SQLException if the file is missing, is not a SQLite database,
     *                      or has an invalid schema
     */
    public static void validateExistingDatabase(Path databasePath) throws SQLException {
        Objects.requireNonNull(databasePath, "databasePath");
        try (Connection connection = Database.openExistingReadOnly(databasePath)) {
            validateSchema(connection);
        }
    }

    /**
     * Validates the schema of an already-open database connection.
     */
    public static void validateSchema(Connection connection) throws SQLException {
        Set<String> tables = queryNames(connection,
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'");
        List<String> missingTables = new ArrayList<>();
        for (String required : REQUIRED_COLUMNS.keySet()) {
            if (!tables.contains(required)) {
                missingTables.add(required);
            }
        }
        if (!missingTables.isEmpty()) {
            throw new SQLException("Invalid Java database schema: missing table(s) " + missingTables
                    + ". Run --init-db against a new database path.");
        }

        for (Map.Entry<String, List<String>> entry : REQUIRED_COLUMNS.entrySet()) {
            Set<String> actualColumns = queryNames(connection, "PRAGMA table_info(" + entry.getKey() + ")", 2);
            List<String> missingColumns = new ArrayList<>();
            for (String required : entry.getValue()) {
                if (!actualColumns.contains(required)) {
                    missingColumns.add(required);
                }
            }
            if (!missingColumns.isEmpty()) {
                throw new SQLException("Invalid Java database schema: table " + entry.getKey()
                        + " is missing column(s) " + missingColumns);
            }
        }

        Set<String> indexes = queryNames(connection,
                "SELECT name FROM sqlite_master WHERE type='index' AND sql IS NOT NULL");
        List<String> missingIndexes = new ArrayList<>();
        for (String required : REQUIRED_INDEXES) {
            if (!indexes.contains(required)) {
                missingIndexes.add(required);
            }
        }
        if (!missingIndexes.isEmpty()) {
            throw new SQLException("Invalid Java database schema: missing index(es) " + missingIndexes);
        }

        List<Integer> versions = queryVersions(connection);
        if (versions.isEmpty() || versions.stream().mapToInt(Integer::intValue).max().orElse(-1) != latestVersion()
                || !versions.contains(latestVersion())) {
            throw new SQLException("Invalid Java database schema: expected schema version " + latestVersion()
                    + ", found versions " + versions);
        }
    }

    private static Set<String> queryNames(Connection connection, String sql) throws SQLException {
        return queryNames(connection, sql, 1);
    }

    private static Set<String> queryNames(Connection connection, String sql, int columnIndex) throws SQLException {
        Set<String> names = new LinkedHashSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) {
                names.add(resultSet.getString(columnIndex));
            }
        }
        return names;
    }

    private static List<Integer> queryVersions(Connection connection) throws SQLException {
        List<Integer> versions = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT version FROM schema_version")) {
            while (resultSet.next()) {
                versions.add(resultSet.getInt(1));
            }
        }
        return versions;
    }

    private static void createSchemaVersionTable(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE schema_version ("
                    + "version INTEGER PRIMARY KEY, "
                    + "applied_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        }
    }

    private static void applyMigration(Connection connection, Migration migration)
            throws IOException, SQLException {
        for (String sql : readStatements(migration.resource())) {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(sql);
            }
        }
        try (PreparedStatement insertVersion =
                     connection.prepareStatement("INSERT INTO schema_version (version) VALUES (?)")) {
            insertVersion.setInt(1, migration.version());
            insertVersion.executeUpdate();
        }
    }

    private static List<String> readStatements(String resource) throws IOException {
        InputStream stream = SchemaManager.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            throw new IOException("Migration resource not found: " + resource);
        }

        StringBuilder script = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().startsWith("--")) {
                    continue;
                }
                script.append(line).append('\n');
            }
        }

        List<String> statements = new ArrayList<>();
        for (String part : script.toString().split(";")) {
            String statement = part.trim();
            if (!statement.isEmpty()) {
                statements.add(statement);
            }
        }
        return statements;
    }

    private static boolean hasDatabaseFiles(Path databasePath) {
        return Files.exists(databasePath)
                || Files.exists(sidecar(databasePath, "-wal"))
                || Files.exists(sidecar(databasePath, "-shm"))
                || Files.exists(sidecar(databasePath, "-journal"));
    }

    private static void deleteCreatedDatabaseFiles(Path databasePath) {
        deleteQuietly(databasePath);
        deleteQuietly(sidecar(databasePath, "-wal"));
        deleteQuietly(sidecar(databasePath, "-shm"));
        deleteQuietly(sidecar(databasePath, "-journal"));
    }

    private static Path sidecar(Path databasePath, String suffix) {
        return databasePath.resolveSibling(databasePath.getFileName().toString() + suffix);
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Best-effort cleanup after a failed initialization.
        }
    }

    private record Migration(int version, String resource) {
    }
}
