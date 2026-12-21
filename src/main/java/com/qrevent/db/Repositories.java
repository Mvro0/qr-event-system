package com.qrevent.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All SQL in one place, grouped by table. Every value is bound with a
 * {@link PreparedStatement}; no user input is concatenated into SQL.
 */
public final class Repositories {

    private Repositories() {
    }

    // ------------------------------------------------------------------
    // registrations
    // ------------------------------------------------------------------
    public static final class Registrations {

        private Registrations() {
        }

        public static long insertPending(Connection c, String name, String phone,
                                         String email, String paymentFile) throws SQLException {
            String sql = "INSERT INTO registrations (name, phone, email, status, payment_file, note) "
                    + "VALUES (?, ?, ?, 'pending', ?, NULL)";
            try (PreparedStatement s = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                s.setString(1, name);
                s.setString(2, phone);
                s.setString(3, email);
                s.setString(4, paymentFile);
                if (s.executeUpdate() != 1) {
                    throw new SQLException("Failed to insert registration");
                }
                try (ResultSet keys = s.getGeneratedKeys()) {
                    if (keys.next()) {
                        return keys.getLong(1);
                    }
                }
            }
            try (PreparedStatement s = c.prepareStatement("SELECT last_insert_rowid()");
                 ResultSet r = s.executeQuery()) {
                if (r.next()) {
                    return r.getLong(1);
                }
            }
            throw new SQLException("Failed to read registration id");
        }

        public static String findStatus(Connection c, long id) throws SQLException {
            try (PreparedStatement s = c.prepareStatement("SELECT status FROM registrations WHERE id = ?")) {
                s.setLong(1, id);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? r.getString(1) : null;
                }
            }
        }

        public static String findPaymentFile(Connection c, long id) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT payment_file FROM registrations WHERE id = ?")) {
                s.setLong(1, id);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? r.getString(1) : null;
                }
            }
        }

        public static List<RegistrationRow> findForAdmin(Connection c, String status,
                                                         String query, int limit) throws SQLException {
            String like = "%" + (query == null ? "" : query.trim()) + "%";
            String order = "pending".equals(status) ? "ASC" : "DESC";
            String sql = "SELECT id, name, phone, email, status, note, payment_file, created_at, decided_at "
                    + "FROM registrations WHERE status = ? AND (name LIKE ? OR email LIKE ? OR phone LIKE ? "
                    + "OR id IN (SELECT reg_id FROM attendees WHERE name LIKE ? OR email LIKE ?)) "
                    + "ORDER BY id " + order + " LIMIT ?";
            List<RegistrationRow> rows = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setString(1, status);
                for (int i = 2; i <= 6; i++) {
                    s.setString(i, like);
                }
                s.setInt(7, limit);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        rows.add(new RegistrationRow(r.getLong("id"), r.getString("name"),
                                r.getString("phone"), r.getString("email"), r.getString("status"),
                                r.getString("note"), r.getString("payment_file"),
                                r.getString("created_at"), r.getString("decided_at")));
                    }
                }
            }
            return rows;
        }

        public static Map<String, Integer> countByStatus(Connection c) throws SQLException {
            Map<String, Integer> counts = new LinkedHashMap<>();
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT status, COUNT(*) FROM registrations GROUP BY status");
                 ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    counts.put(r.getString(1), r.getInt(2));
                }
            }
            return counts;
        }

        public static boolean updateDecision(Connection c, long id, String status,
                                             String note) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE registrations SET status = ?, note = ?, decided_at = CURRENT_TIMESTAMP "
                            + "WHERE id = ?")) {
                s.setString(1, status);
                s.setString(2, note);
                s.setLong(3, id);
                return s.executeUpdate() == 1;
            }
        }
    }

    // ------------------------------------------------------------------
    // attendees
    // ------------------------------------------------------------------
    public static final class Attendees {

        private Attendees() {
        }

        public static void insert(Connection c, long registrationId, String name, String email,
                                  boolean leader, String token) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO attendees (reg_id, name, email, is_leader, token) VALUES (?, ?, ?, ?, ?)")) {
                s.setLong(1, registrationId);
                s.setString(2, name);
                s.setString(3, email);
                s.setInt(4, leader ? 1 : 0);
                s.setString(5, token);
                if (s.executeUpdate() != 1) {
                    throw new SQLException("Failed to insert attendee");
                }
            }
        }

        public static boolean tokenExists(Connection c, String token) throws SQLException {
            try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM attendees WHERE token = ?")) {
                s.setString(1, token);
                try (ResultSet r = s.executeQuery()) {
                    return r.next();
                }
            }
        }

        public static String firstActiveEmail(Connection c, List<String> emails) throws SQLException {
            if (emails.isEmpty()) {
                return null;
            }
            String marks = String.join(", ", emails.stream().map(e -> "?").toList());
            String sql = "SELECT a.email FROM attendees a JOIN registrations g ON g.id = a.reg_id "
                    + "WHERE g.status != 'rejected' AND a.email IN (" + marks + ") LIMIT 1";
            try (PreparedStatement s = c.prepareStatement(sql)) {
                for (int i = 0; i < emails.size(); i++) {
                    s.setString(i + 1, emails.get(i));
                }
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? r.getString(1) : null;
                }
            }
        }

        /**
         * Pending and accepted attendees reserve seats; rejected ones release them.
         */
        public static int countOccupiedSeats(Connection c) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT COUNT(*) FROM attendees a JOIN registrations g ON g.id = a.reg_id "
                            + "WHERE g.status != 'rejected'");
                 ResultSet r = s.executeQuery()) {
                return r.next() ? r.getInt(1) : 0;
            }
        }

        public static List<AttendeeRow> findByRegistrationIds(Connection c,
                                                              List<Long> registrationIds) throws SQLException {
            if (registrationIds.isEmpty()) {
                return List.of();
            }
            String marks = String.join(", ", registrationIds.stream().map(id -> "?").toList());
            String sql = "SELECT id, reg_id, name, email, is_leader, token, email_sent, used, used_at "
                    + "FROM attendees WHERE reg_id IN (" + marks + ") ORDER BY is_leader DESC, id";
            List<AttendeeRow> rows = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement(sql)) {
                for (int i = 0; i < registrationIds.size(); i++) {
                    s.setLong(i + 1, registrationIds.get(i));
                }
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        rows.add(readAttendee(r));
                    }
                }
            }
            return rows;
        }

        public static List<AttendeeRow> findByRegistration(Connection c, long registrationId)
                throws SQLException {
            return findByRegistrationIds(c, List.of(registrationId));
        }

        public static AttendeeInfo findByToken(Connection c, String token) throws SQLException {
            String sql = "SELECT a.id, a.reg_id, a.name, a.email, a.token, a.is_leader, a.used, a.used_at, "
                    + "g.name AS reg_name, g.phone, g.status "
                    + "FROM attendees a JOIN registrations g ON g.id = a.reg_id WHERE a.token = ?";
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setString(1, token);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? readInfo(r) : null;
                }
            }
        }

        public static AttendeeInfo findById(Connection c, long id) throws SQLException {
            String sql = "SELECT a.id, a.reg_id, a.name, a.email, a.token, a.is_leader, a.used, a.used_at, "
                    + "g.name AS reg_name, g.phone, g.status "
                    + "FROM attendees a JOIN registrations g ON g.id = a.reg_id WHERE a.id = ?";
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setLong(1, id);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? readInfo(r) : null;
                }
            }
        }

        public static List<AttendeeInfo> search(Connection c, String query, int limit)
                throws SQLException {
            String like = "%" + (query == null ? "" : query.trim()) + "%";
            String sql = "SELECT a.id, a.reg_id, a.name, a.email, a.token, a.is_leader, a.used, a.used_at, "
                    + "g.name AS reg_name, g.phone, g.status "
                    + "FROM attendees a JOIN registrations g ON g.id = a.reg_id "
                    + "WHERE g.status = 'accepted' AND (a.name LIKE ? OR a.email LIKE ? OR g.phone LIKE ? "
                    + "OR a.token = ?) ORDER BY a.id LIMIT ?";
            List<AttendeeInfo> rows = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setString(1, like);
                s.setString(2, like);
                s.setString(3, like);
                s.setString(4, query == null ? "" : query.trim());
                s.setInt(5, limit);
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        rows.add(readInfo(r));
                    }
                }
            }
            return rows;
        }

        /**
         * Marks a ticket used exactly once. Returns false when it was already
         * used (or does not exist).
         */
        public static boolean markUsed(Connection c, long attendeeId, long volunteerId)
                throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE attendees SET used = 1, used_at = CURRENT_TIMESTAMP, scanned_by = ? "
                            + "WHERE id = ? AND used = 0")) {
                s.setLong(1, volunteerId);
                s.setLong(2, attendeeId);
                return s.executeUpdate() == 1;
            }
        }

        public static void markEmailSent(Connection c, long attendeeId) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE attendees SET email_sent = 1 WHERE id = ?")) {
                s.setLong(1, attendeeId);
                s.executeUpdate();
            }
        }

        private static AttendeeRow readAttendee(ResultSet r) throws SQLException {
            return new AttendeeRow(r.getLong("id"), r.getLong("reg_id"), r.getString("name"),
                    r.getString("email"), r.getInt("is_leader") != 0, r.getString("token"),
                    r.getInt("email_sent") != 0, r.getInt("used") != 0, r.getString("used_at"));
        }

        private static AttendeeInfo readInfo(ResultSet r) throws SQLException {
            return new AttendeeInfo(r.getLong("id"), r.getLong("reg_id"), r.getString("name"),
                    r.getString("email"), r.getString("token"), r.getInt("is_leader") != 0, r.getInt("used") != 0,
                    r.getString("used_at"), r.getString("reg_name"), r.getString("phone"),
                    r.getString("status"));
        }
    }

    // ------------------------------------------------------------------
    // volunteers
    // ------------------------------------------------------------------
    public static final class Volunteers {

        private Volunteers() {
        }

        public static long insert(Connection c, String name, String token) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO volunteers (name, token) VALUES (?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                s.setString(1, name);
                s.setString(2, token);
                if (s.executeUpdate() != 1) {
                    throw new SQLException("Failed to insert volunteer");
                }
                try (ResultSet keys = s.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : -1;
                }
            }
        }

        public static VolunteerRow findByToken(Connection c, String token) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT id, name, token, active, last_seen, created_at FROM volunteers WHERE token = ?")) {
                s.setString(1, token);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? read(r) : null;
                }
            }
        }

        public static List<VolunteerRow> list(Connection c) throws SQLException {
            List<VolunteerRow> rows = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT id, name, token, active, last_seen, created_at FROM volunteers ORDER BY id");
                 ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    rows.add(read(r));
                }
            }
            return rows;
        }

        public static boolean setActive(Connection c, long id, boolean active) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE volunteers SET active = ? WHERE id = ?")) {
                s.setInt(1, active ? 1 : 0);
                s.setLong(2, id);
                return s.executeUpdate() == 1;
            }
        }

        public static void touch(Connection c, long id) throws SQLException {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE volunteers SET last_seen = CURRENT_TIMESTAMP WHERE id = ?")) {
                s.setLong(1, id);
                s.executeUpdate();
            }
        }

        private static VolunteerRow read(ResultSet r) throws SQLException {
            return new VolunteerRow(r.getLong("id"), r.getString("name"), r.getString("token"),
                    r.getInt("active") != 0, r.getString("last_seen"), r.getString("created_at"));
        }
    }

    // ------------------------------------------------------------------
    // settings
    // ------------------------------------------------------------------
    public static final class Settings {

        private Settings() {
        }

        public static Map<String, String> findAll(Connection c) throws SQLException {
            Map<String, String> settings = new LinkedHashMap<>();
            try (PreparedStatement s = c.prepareStatement("SELECT key, value FROM settings");
                 ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    settings.put(r.getString(1), r.getString(2));
                }
            }
            return settings;
        }

        public static String find(Connection c, String key) throws SQLException {
            try (PreparedStatement s = c.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
                s.setString(1, key);
                try (ResultSet r = s.executeQuery()) {
                    return r.next() ? r.getString(1) : null;
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // records
    // ------------------------------------------------------------------
    public record RegistrationRow(long id, String name, String phone, String email,
                                  String status, String note, String paymentFile,
                                  String createdAt, String decidedAt) {
    }

    public record AttendeeRow(long id, long registrationId, String name, String email,
                              boolean leader, String token, boolean emailSent,
                              boolean used, String usedAt) {
    }

    public record AttendeeInfo(long id, long registrationId, String name, String email,
                               String token, boolean leader, boolean used, String usedAt,
                               String registrationName, String phone, String registrationStatus) {
    }

    public record VolunteerRow(long id, String name, String token, boolean active,
                               String lastSeen, String createdAt) {
    }
}
