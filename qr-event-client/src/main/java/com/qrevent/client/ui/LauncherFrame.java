package com.qrevent.client.ui;

import com.qrevent.client.config.ClientConfig;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;

/**
 * Minimal Phase 1 launcher window proving that the Swing client starts.
 * Business screens are intentionally not implemented in this phase.
 */
public final class LauncherFrame extends JFrame {

    public LauncherFrame(ClientConfig config) {
        super("QR Event System");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);

        JPanel content = new JPanel(new BorderLayout(0, 16));
        content.setBorder(BorderFactory.createEmptyBorder(28, 32, 24, 32));

        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("QR Event System");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 26f));
        title.setAlignmentX(LEFT_ALIGNMENT);

        JLabel subtitle = new JLabel("Phase 1 Foundation - Desktop Client");
        subtitle.setFont(subtitle.getFont().deriveFont(Font.PLAIN, 15f));
        subtitle.setAlignmentX(LEFT_ALIGNMENT);

        header.add(title);
        header.add(Box.createVerticalStrut(6));
        header.add(subtitle);
        content.add(header, BorderLayout.NORTH);

        JPanel details = new JPanel();
        details.setLayout(new BoxLayout(details, BoxLayout.Y_AXIS));

        details.add(infoLabel("Server: " + config.getServerHost() + ":" + config.getServerPort()));
        details.add(Box.createVerticalStrut(6));
        details.add(infoLabel("TLS truststore: " + config.getTls().getTruststorePath()));
        details.add(Box.createVerticalStrut(6));
        details.add(infoLabel("Hostname/IP verification: required (always enabled)"));
        details.add(Box.createVerticalStrut(6));
        details.add(infoLabel("Language: " + config.getLanguage()));
        details.add(Box.createVerticalStrut(16));
        details.add(infoLabel("TLS connectivity and all business screens are implemented in later phases."));

        content.add(details, BorderLayout.CENTER);

        JButton closeButton = new JButton("Close");
        closeButton.addActionListener(event -> dispose());

        JPanel footer = new JPanel(new BorderLayout());
        footer.add(closeButton, BorderLayout.EAST);
        content.add(footer, BorderLayout.SOUTH);

        setContentPane(content);
        setMinimumSize(new Dimension(600, 320));
        pack();
        setLocationRelativeTo(null);
    }

    private static JLabel infoLabel(String text) {
        JLabel label = new JLabel(text);
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }
}
