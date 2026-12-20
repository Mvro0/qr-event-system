package com.qrevent.server.db;

import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Explicit SQLite transaction helpers.
 *
 * <p>sqlite-jdbc supports immediate write transactions by setting the
 * connection transaction mode to {@link SQLiteConfig.TransactionMode#IMMEDIATE}
 * and then calling {@link Connection#setAutoCommit(boolean)} with
 * {@code false}. sqlite-jdbc issues {@code BEGIN IMMEDIATE} on the first
 * statement issued in the transaction. This is the verified strategy used for
 * registration writes; nested JDBC transactions are rejected.</p>
 */
public final class DatabaseTransactions {

    private DatabaseTransactions() {
        // Utility class.
    }

    @FunctionalInterface
    public interface SqlWork<T> {
        T execute(Connection connection) throws SQLException;
    }

    /**
     * Runs {@code work} inside one {@code BEGIN IMMEDIATE} transaction on a
     * newly opened connection and closes the connection afterwards.
     */
    public static <T> T executeImmediate(Path databasePath, SqlWork<T> work) throws SQLException {
        Objects.requireNonNull(databasePath, "databasePath");
        Objects.requireNonNull(work, "work");
        try (Connection connection = Database.openExisting(databasePath)) {
            return executeImmediate(connection, work);
        }
    }

    /**
     * Runs {@code work} inside one {@code BEGIN IMMEDIATE} transaction.
     *
     * <p>The caller owns the connection. The connection must be in auto-commit
     * mode before this call; a second nested transaction is never started.</p>
     */
    public static <T> T executeImmediate(Connection connection, SqlWork<T> work) throws SQLException {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(work, "work");
        if (connection.isClosed()) {
            throw new SQLException("Cannot start transaction on a closed connection");
        }
        if (!connection.getAutoCommit()) {
            throw new SQLException("Nested database transactions are not allowed");
        }
        if (!(connection instanceof SQLiteConnection sqliteConnection)) {
            throw new SQLException("SQLite JDBC connection required for immediate transaction");
        }

        sqliteConnection.setCurrentTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        connection.setAutoCommit(false);
        try {
            T result = work.execute(connection);
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException | Error e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackError) {
                e.addSuppressed(rollbackError);
            }
            throw e;
        } finally {
            try {
                if (!connection.isClosed()) {
                    connection.setAutoCommit(true);
                }
            } catch (SQLException ignored) {
                // The connection is closed by the caller; a failed reset is not fatal.
            }
        }
    }
}
