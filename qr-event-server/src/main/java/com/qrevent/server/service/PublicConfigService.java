package com.qrevent.server.service;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.db.AttendeeRepository;
import com.qrevent.server.db.Database;
import com.qrevent.server.db.SettingsRepository;
import com.qrevent.server.db.SqlErrors;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Builds the public event configuration response from the current database
 * settings and seat occupancy.
 *
 * <p>Database setting keys keep the legacy snake_case names
 * ({@code badge_mode}, {@code badge_number}, {@code payment_note},
 * {@code vodafone_cash}, {@code instapay}). Configured event defaults are used
 * when a setting is absent.</p>
 */
public final class PublicConfigService {

    private static final Logger LOGGER = Logger.getLogger(PublicConfigService.class.getName());

    public static final String SETTING_BADGE_MODE = "badge_mode";
    public static final String SETTING_BADGE_NUMBER = "badge_number";
    public static final String SETTING_PAYMENT_NOTE = "payment_note";
    public static final String SETTING_VODAFONE_CASH = "vodafone_cash";
    public static final String SETTING_INSTAPAY = "instapay";

    private final Path databasePath;
    private final ServerConfig config;
    private final SettingsRepository settingsRepository;
    private final AttendeeRepository attendeeRepository;

    public PublicConfigService(ServerConfig config) {
        this(config, new SettingsRepository(), new AttendeeRepository());
    }

    PublicConfigService(ServerConfig config,
                        SettingsRepository settingsRepository,
                        AttendeeRepository attendeeRepository) {
        this.config = Objects.requireNonNull(config, "config");
        this.databasePath = config.getDatabasePath();
        this.settingsRepository = Objects.requireNonNull(settingsRepository, "settingsRepository");
        this.attendeeRepository = Objects.requireNonNull(attendeeRepository, "attendeeRepository");
    }

    public JsonObject getPublicConfig() throws ServiceException {
        try (Connection connection = Database.openExisting(databasePath)) {
            Map<String, String> settings = settingsRepository.findAll(connection);
            int used = attendeeRepository.countOccupiedSeats(connection);
            int remaining = Math.max(config.getMaxSeats() - used, 0);

            String badgeMode = settings.getOrDefault(SETTING_BADGE_MODE, "hidden");
            int customBadgeNumber = parseBadgeNumber(settings.get(SETTING_BADGE_NUMBER));

            JsonObject payload = new JsonObject();
            payload.addProperty("eventName", config.getEventName());
            payload.addProperty("paymentNote", settingOrDefault(settings, SETTING_PAYMENT_NOTE,
                    config.getPaymentNote()));
            payload.addProperty("vodafoneCash", settingOrDefault(settings, SETTING_VODAFONE_CASH,
                    config.getVodafoneCash()));
            payload.addProperty("instapay", settingOrDefault(settings, SETTING_INSTAPAY,
                    config.getInstapay()));
            payload.addProperty("price", config.getTicketPrice());
            payload.addProperty("closed", remaining <= 0);
            if ("real".equals(badgeMode)) {
                payload.addProperty("badge", remaining);
            } else if ("custom".equals(badgeMode)) {
                payload.addProperty("badge", customBadgeNumber);
            } else {
                payload.add("badge", JsonNull.INSTANCE);
            }
            payload.addProperty("maxCompanions", config.getMaxCompanions());
            return payload;
        } catch (SQLException e) {
            if (SqlErrors.isBusyOrLocked(e)) {
                throw new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
            }
            LOGGER.log(Level.SEVERE, "Failed to load public configuration: " + e.getClass().getSimpleName());
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Unable to load event configuration");
        }
    }

    private static String settingOrDefault(Map<String, String> settings, String key, String fallback) {
        return settings.containsKey(key) ? settings.get(key) : fallback;
    }

    private static int parseBadgeNumber(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
