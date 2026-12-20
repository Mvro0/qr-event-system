package com.qrevent.server.db;

import java.sql.SQLException;

/**
 * Classification helpers for SQLite JDBC exceptions.
 */
public final class SqlErrors {

    private static final int SQLITE_BUSY = 5;
    private static final int SQLITE_LOCKED = 6;
    private static final int SQLITE_CONSTRAINT = 19;

    private SqlErrors() {
        // Utility class.
    }

    /**
     * Returns true when the failure is SQLite busy/locked contention.
     */
    public static boolean isBusyOrLocked(SQLException exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql) {
                int code = sql.getErrorCode();
                if (code == SQLITE_BUSY || code == SQLITE_LOCKED) {
                    return true;
                }
                String message = sql.getMessage();
                if (message != null && (message.contains("SQLITE_BUSY") || message.contains("SQLITE_LOCKED"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns true when the failure is a SQLite uniqueness constraint.
     */
    public static boolean isUniqueConstraint(SQLException exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql) {
                if (sql.getErrorCode() == SQLITE_CONSTRAINT
                        && sql.getMessage() != null
                        && sql.getMessage().contains("UNIQUE constraint failed")) {
                    return true;
                }
            }
        }
        return false;
    }
}
