package com.qrevent.server.logging;

import java.util.Date;
import java.util.Locale;
import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Configures java.util.logging for the standalone server process.
 *
 * <p>Phase 1 configures console logging only. File logging under the
 * configured logs directory is reserved for a later phase.</p>
 */
public final class LoggingConfigurator {

    private LoggingConfigurator() {
        // Utility class.
    }

    public static void configure(String levelName) {
        Level level = parseLevel(levelName);
        Logger root = Logger.getLogger("");
        root.setLevel(level);
        for (Handler handler : root.getHandlers()) {
            root.removeHandler(handler);
        }
        ConsoleHandler console = new ConsoleHandler();
        console.setLevel(level);
        console.setFormatter(new ServerLogFormatter());
        root.addHandler(console);
    }

    private static Level parseLevel(String levelName) {
        if (levelName == null || levelName.isBlank()) {
            return Level.INFO;
        }
        try {
            return Level.parse(levelName.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid logging.level: " + levelName
                    + ". Expected one of: SEVERE, WARNING, INFO, CONFIG, FINE, FINER, FINEST", e);
        }
    }

    private static final class ServerLogFormatter extends Formatter {

        @Override
        public String format(LogRecord record) {
            String timestamp = String.format("%1$tF %1$tT", new Date(record.getMillis()));
            return timestamp + " " + record.getLevel().getName() + " "
                    + record.getLoggerName() + " - " + formatMessage(record) + System.lineSeparator();
        }
    }
}
