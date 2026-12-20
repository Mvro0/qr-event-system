package com.qrevent.client;

import com.qrevent.client.config.ClientConfig;
import com.qrevent.client.ui.LauncherFrame;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Independent Swing desktop client entry point for the Phase 1 foundation.
 *
 * <p>This phase shows a minimal launcher window only. Registration, admin,
 * volunteer, and QR screens are implemented in later phases.</p>
 */
public final class ClientMain {

    private static final Logger LOGGER = Logger.getLogger(ClientMain.class.getName());

    private ClientMain() {
        // Entry point only.
    }

    public static void main(String[] args) {
        final ClientConfig config;
        try {
            config = loadConfig(args);
        } catch (Exception e) {
            System.err.println("Client startup failed: " + e.getMessage());
            return;
        }

        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception e) {
                LOGGER.log(Level.FINE, "System look and feel is unavailable; using default", e);
            }
            new LauncherFrame(config).setVisible(true);
        });
    }

    private static ClientConfig loadConfig(String[] args) throws Exception {
        if (args.length == 0) {
            return ClientConfig.loadOrDefault(ClientConfig.DEFAULT_CONFIG_PATH);
        }
        if (args.length == 2 && "--config".equals(args[0])) {
            return ClientConfig.load(Path.of(args[1]));
        }
        throw new IllegalArgumentException("Usage: java -jar qr-event-client.jar [--config <path>]");
    }
}
