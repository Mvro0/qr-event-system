package com.qrevent.server.db;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/**
 * Opens SQLite JDBC connections for the Java database.
 *
 * <p>Calling {@link #open(Path)} on a non-existent path creates an empty
 * SQLite file. Only {@link SchemaManager#initializeNewDatabase(Path)} and
 * explicit database tests should call it for a new path. Normal server startup
 * must use {@link #openExisting(Path)} so a missing database is never created
 * implicitly.</p>
 */
public final class Database {

    private static final String SQLITE_DRIVER = "org.sqlite.JDBC";
    private static final int BUSY_TIMEOUT_MS = 5000;

    private Database() {
        // Utility class.
    }

    /**
     * Opens a SQLite connection only when the database file already exists.
     *
     * @throws SQLException when the database file is missing or cannot be opened
     */
    public static Connection openExisting(Path databasePath) throws SQLException {
        Objects.requireNonNull(databasePath, "databasePath");
        Path absolute = databasePath.toAbsolutePath().normalize();
        requireExisting(absolute);
        return openInternal(absolute, false);
    }

    /**
     * Opens an existing database through a SQLite {@code immutable} read-only
     * URI. This does not apply pragmas, create WAL/SHM sidecar files, or
     * initialize the file, so it is safe for startup validation of valid and
     * invalid database files alike. Callers must only use it before the server
     * begins accepting writes (an immutable connection assumes the file does
     * not change while it is open).
     */
    public static Connection openExistingReadOnly(Path databasePath) throws SQLException {
        Objects.requireNonNull(databasePath, "databasePath");
        Path absolute = databasePath.toAbsolutePath().normalize();
        requireExisting(absolute);
        try {
            Class.forName(SQLITE_DRIVER);
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver is not available on the classpath", e);
        }
        String url = "jdbc:sqlite:" + absolute.toUri() + "?immutable=1";
        return DriverManager.getConnection(url);
    }

    private static void requireExisting(Path absolute) throws SQLException {
        if (!Files.isRegularFile(absolute)) {
            throw new SQLException("Java database file not found: " + absolute
                    + ". Run the server with --init-db to initialize a new Java database.");
        }
    }

    /**
     * Opens a SQLite connection and applies the standard connection pragmas.
     *
     * <p>The caller owns the returned connection and must close it.</p>
     */
    public static Connection open(Path databasePath) throws SQLException {
        Objects.requireNonNull(databasePath, "databasePath");
        try {
            Class.forName(SQLITE_DRIVER);
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver is not available on the classpath", e);
        }

        return openInternal(databasePath.toAbsolutePath().normalize(), true);
    }

    private static Connection openInternal(Path absolute, boolean configureJournalMode) throws SQLException {
        String url = "jdbc:sqlite:" + absolute;
        Connection connection = DriverManager.getConnection(url);
        try {
            applyConnectionSettings(connection, configureJournalMode);
            return connection;
        } catch (SQLException e) {
            try {
                connection.close();
            } catch (SQLException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }

    private static void applyConnectionSettings(Connection connection, boolean configureJournalMode)
            throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = " + BUSY_TIMEOUT_MS);
            statement.execute("PRAGMA foreign_keys = ON");
            if (configureJournalMode) {
                statement.execute("PRAGMA journal_mode = WAL");
            }
            statement.execute("PRAGMA synchronous = NORMAL");
            statement.execute("PRAGMA temp_store = MEMORY");
        }
    }
}
