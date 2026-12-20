package com.qrevent.server.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Prepared-statement access to the {@code attendees} table.
 */
public final class AttendeeRepository {

    /**
     * Returns the first email (in request order) belonging to a non-rejected
     * registration, or {@code null} when none of the emails is active.
     */
    public String findFirstActiveEmail(Connection connection, List<String> normalizedEmails) throws SQLException {
        Objects.requireNonNull(normalizedEmails, "normalizedEmails");
        if (normalizedEmails.isEmpty()) {
            return null;
        }
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < normalizedEmails.size(); i++) {
            if (i > 0) {
                placeholders.append(", ");
            }
            placeholders.append('?');
        }
        String sql = "SELECT a.email FROM attendees a JOIN registrations g ON g.id = a.reg_id "
                + "WHERE g.status != 'rejected' AND a.email IN (" + placeholders + ") LIMIT 1";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < normalizedEmails.size(); i++) {
                statement.setString(i + 1, normalizedEmails.get(i));
            }
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }

    /**
     * Counts attendees linked to registrations whose status is not rejected.
     * Pending and accepted registrations reserve seats; rejected registrations
     * release them.
     */
    public int countOccupiedSeats(Connection connection) throws SQLException {
        String sql = "SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id = a.reg_id "
                + "WHERE g.status != 'rejected'";
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }

    public boolean tokenExists(Connection connection, String token) throws SQLException {
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT 1 FROM attendees WHERE token = ?")) {
            statement.setString(1, token);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    public void insert(Connection connection,
                       long registrationId,
                       String name,
                       String email,
                       boolean leader,
                       String token) throws SQLException {
        String sql = "INSERT INTO attendees (reg_id, name, email, is_leader, token) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, registrationId);
            statement.setString(2, name);
            statement.setString(3, email);
            statement.setInt(4, leader ? 1 : 0);
            statement.setString(5, token);
            int updated = statement.executeUpdate();
            if (updated != 1) {
                throw new SQLException("Failed to insert attendee");
            }
        }
    }

    public List<AttendeeRow> findByRegistrationId(Connection connection, long registrationId) throws SQLException {
        String sql = "SELECT id, reg_id, name, email, is_leader, token, email_sent, used, used_at, scanned_by "
                + "FROM attendees WHERE reg_id = ? ORDER BY is_leader DESC, id";
        List<AttendeeRow> attendees = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, registrationId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    attendees.add(new AttendeeRow(
                            resultSet.getLong("id"),
                            resultSet.getLong("reg_id"),
                            resultSet.getString("name"),
                            resultSet.getString("email"),
                            resultSet.getInt("is_leader") != 0,
                            resultSet.getString("token")));
                }
            }
        }
        return attendees;
    }

    public record AttendeeRow(long id,
                              long registrationId,
                              String name,
                              String email,
                              boolean leader,
                              String token) {
    }
}
