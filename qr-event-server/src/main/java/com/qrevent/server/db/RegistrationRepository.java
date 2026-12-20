package com.qrevent.server.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Prepared-statement access to the {@code registrations} table.
 */
public final class RegistrationRepository {

    public long insertPending(Connection connection,
                              String name,
                              String phone,
                              String email,
                              String paymentFile) throws SQLException {
        String sql = "INSERT INTO registrations (name, phone, email, status, payment_file, note) "
                + "VALUES (?, ?, ?, 'pending', ?, NULL)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, name);
            statement.setString(2, phone);
            statement.setString(3, email);
            statement.setString(4, paymentFile);
            int updated = statement.executeUpdate();
            if (updated != 1) {
                throw new SQLException("Failed to insert registration");
            }
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }
        try (PreparedStatement fallback = connection.prepareStatement("SELECT last_insert_rowid()");
             ResultSet resultSet = fallback.executeQuery()) {
            if (resultSet.next()) {
                return resultSet.getLong(1);
            }
        }
        throw new SQLException("Failed to read generated registration id");
    }

    public boolean existsById(Connection connection, long registrationId) throws SQLException {
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT 1 FROM registrations WHERE id = ?")) {
            statement.setLong(1, registrationId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    public String findStatusById(Connection connection, long registrationId) throws SQLException {
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT status FROM registrations WHERE id = ?")) {
            statement.setLong(1, registrationId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }
}
