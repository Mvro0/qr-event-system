package com.qrevent.server.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Prepared-statement access to the {@code settings} key/value table.
 */
public final class SettingsRepository {

    public Map<String, String> findAll(Connection connection) throws SQLException {
        Map<String, String> settings = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT key, value FROM settings");
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                settings.put(resultSet.getString(1), resultSet.getString(2));
            }
        }
        return settings;
    }

    public String findValue(Connection connection, String key) throws SQLException {
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT value FROM settings WHERE key = ?")) {
            statement.setString(1, key);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString(1) : null;
            }
        }
    }
}
