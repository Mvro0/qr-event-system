package com.qrevent.tickets;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.qrevent.ServiceException;
import com.qrevent.protocol.ResponseCode;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;

/**
 * Ticket QR payloads and images.
 *
 * <p>A ticket QR contains {@code QREVENT:TICKET:<attendee token>}. The token is
 * a random 128-bit value stored in the database, so a forged QR cannot guess a
 * valid ticket.</p>
 */
public final class QrTickets {

    public static final String PREFIX = "QREVENT:TICKET:";

    private QrTickets() {
    }

    public static String encode(String attendeeToken) {
        return PREFIX + attendeeToken;
    }

    /**
     * Extracts the attendee token from a scanned QR payload.
     */
    public static String parse(String content) throws ServiceException {
        if (content == null || !content.startsWith(PREFIX)) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Not a QR Event ticket");
        }
        String token = content.substring(PREFIX.length()).trim();
        if (token.isEmpty() || token.length() > 200) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Invalid ticket QR");
        }
        return token;
    }

    public static byte[] qrPng(String content, int size) throws ServiceException {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(content, BarcodeFormat.QR_CODE, size, size,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                            EncodeHintType.MARGIN, 1));
            BufferedImage image = new BufferedImage(matrix.getWidth(), matrix.getHeight(),
                    BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    image.setRGB(x, y, matrix.get(x, y) ? Color.BLACK.getRGB() : Color.WHITE.getRGB());
                }
            }
            return toPng(image);
        } catch (WriterException | IOException e) {
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Unable to create the ticket QR");
        }
    }

    /**
     * A simple printable ticket: title, attendee name, and QR code.
     */
    public static byte[] ticketPng(String eventName, String attendeeName, String token)
            throws ServiceException {
        BufferedImage qr = readPng(qrPng(encode(token), 420));
        int width = 520;
        int height = 620;
        BufferedImage ticket = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = ticket.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(0x1F4E79));
            g.fillRect(0, 0, width, 90);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 24));
            g.drawString(safe(eventName, 26), 24, 40);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
            g.drawString("Event ticket", 24, 68);
            g.setColor(new Color(0x222222));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
            g.drawString(safe(attendeeName, 36), 24, 130);
            g.drawImage(qr, 50, 160, null);
            g.setColor(new Color(0x555555));
            g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            g.drawString(token, 24, 600);
        } finally {
            g.dispose();
        }
        try {
            return toPng(ticket);
        } catch (IOException e) {
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Unable to create the ticket image");
        }
    }

    private static BufferedImage readPng(byte[] png) throws ServiceException {
        try {
            BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(png));
            if (image == null) {
                throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Unable to read the QR image");
            }
            return image;
        } catch (IOException e) {
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Unable to read the QR image");
        }
    }

    private static byte[] toPng(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }

    private static String safe(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "...";
    }
}
