package com.qrevent.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * Opens, initializes, and validates the SQLite database.
 */
public final class Database {

    private static final List<String> REQUIRED_TABLES =
            List.of("registrations", "attendees", "volunteers", "settings");

    private Database() {
    }

    /**
     * Opens an existing database with the normal connection pragmas.
     */
    public static Connection openExisting(Path path) throws SQLException {
        Path absolute = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) {
            throw new SQLException("Database not found: " + absolute + ". Run --init-db first.");
        }
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + absolute);
        configure(connection, false);
        return connection;
    }

    /**
     * Creates a new database and the schema. Refuses to touch an existing file.
     */
    public static void initialize(Path path) throws SQLException, IOException {
        Path absolute = path.toAbsolutePath().normalize();
        if (Files.exists(absolute) || Files.exists(sibling(absolute, "-wal"))
                || Files.exists(sibling(absolute, "-shm"))) {
            throw new IOException("Database already exists: " + absolute);
        }
        Files.createDirectories(absolute.getParent());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + absolute);
             Statement statement = connection.createStatement()) {
            configure(connection, true);
            for (String sql : schema().split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }

    /**
     * Validates an existing database without modifying it.
     */
    public static void validateExisting(Path path) throws SQLException {
        Path absolute = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) {
            throw new SQLException("Database not found: " + absolute + ". Run --init-db first.");
        }
        String url = "jdbc:sqlite:" + absolute.toUri() + "?immutable=1";
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            for (String table : REQUIRED_TABLES) {
                try (ResultSet result = statement.executeQuery(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name='" + table + "'")) {
                    if (!result.next()) {
                        throw new SQLException("Database is missing table: " + table);
                    }
                }
            }
        }
    }

    private static void configure(Connection connection, boolean initialize) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA synchronous = NORMAL");
            statement.execute("PRAGMA temp_store = MEMORY");
            if (initialize) {
                statement.execute("PRAGMA journal_mode = WAL");
            }
        }
    }

    private static String schema() throws IOException {
        try (InputStream input = Database.class.getResourceAsStream("/schema.sql")) {
            if (input == null) {
                throw new IOException("schema.sql is missing from the classpath");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path sibling(Path path, String suffix) {
        return path.resolveSibling(path.getFileName() + suffix);
    }
}
