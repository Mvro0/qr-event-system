package com.qrevent;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.qrevent.admin.AdminService;
import com.qrevent.db.Database;
import com.qrevent.protocol.Command;
import com.qrevent.protocol.Message;
import com.qrevent.registration.ImageStore;
import com.qrevent.registration.RegistrationService;
import com.qrevent.registration.RegistrationValidator;
import com.qrevent.server.Router;
import com.qrevent.tickets.EmailSender;
import com.qrevent.volunteer.VolunteerService;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared fixtures: a temporary configuration, an initialized database, all
 * services wired together, and small JSON/image builders.
 */
public final class TestSupport {

    public static final String ADMIN_USER = "admin";
    public static final String ADMIN_PASSWORD = "admin-password";
    public static final String KEYSTORE_PASSWORD = "changeit";
    private static final String ADMIN_HASH =
            Auth.PasswordHasher.hash(ADMIN_PASSWORD.toCharArray());
    private static final AtomicInteger REQUEST_IDS = new AtomicInteger();

    private TestSupport() {
    }

    public static Config config(Path dir) throws IOException {
        return config(dir, new Properties());
    }

    public static Config config(Path dir, Properties overrides) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("database.path", dir.resolve("event.db").toString());
        properties.setProperty("runtime.uploads.dir", dir.resolve("uploads").toString());
        properties.setProperty("runtime.logs.dir", dir.resolve("logs").toString());
        properties.setProperty("runtime.backups.dir", dir.resolve("backups").toString());
        properties.setProperty("admin.username", ADMIN_USER);
        properties.setProperty("admin.passwordHash", ADMIN_HASH);
        properties.setProperty("security.rateLimit.exemptLocalhost", "false");
        properties.setProperty("security.rateLimit.maxAttempts", "100");
        properties.setProperty("security.adminLogin.maxAttempts", "100");
        properties.setProperty("event.maxSeats", "10");
        properties.putAll(overrides);
        Path file = dir.resolve("server.properties");
        try (var writer = Files.newBufferedWriter(file)) {
            properties.store(writer, null);
        }
        return Config.load(file);
    }

    public static Config initializedConfig(Path dir) throws Exception {
        Config config = config(dir);
        Database.initialize(config.database);
        return config;
    }

    public record Services(Config config, ImageStore images, RegistrationService registration,
                           Auth.Sessions sessions, AdminService admin,
                           VolunteerService volunteer, Router router) {
    }

    public static Services services(Config config, EmailSender email) throws Exception {
        Database.validateExisting(config.database);
        ImageStore images = new ImageStore(config.uploads, config.imageConcurrency);
        RegistrationService registration = new RegistrationService(config,
                new RegistrationValidator(config.maxCompanions), images,
                new RateLimiter(config.registerMaxAttempts, config.registerWindowSeconds,
                        config.registerExemptLocalhost, config.maxTrackedAddresses));
        Auth.Sessions sessions = new Auth.Sessions(config.sessionTtlSeconds);
        AdminService admin = new AdminService(config, sessions,
                new RateLimiter(config.loginMaxAttempts, config.loginWindowSeconds, false,
                        config.maxTrackedAddresses),
                images, email);
        VolunteerService volunteer = new VolunteerService(config, sessions,
                new RateLimiter(config.loginMaxAttempts, config.loginWindowSeconds, false,
                        config.maxTrackedAddresses));
        Router router = new Router(config, registration, admin, volunteer, sessions);
        return new Services(config, images, registration, sessions, admin, volunteer, router);
    }

    public static Message.Response call(Router router, Command command, JsonObject payload,
                                        String sessionToken) {
        Message.Request request = new Message.Request(1, "req-" + REQUEST_IDS.incrementAndGet(),
                command, sessionToken, payload == null ? new JsonObject() : payload);
        return router.route(request, "203.0.113.9");
    }

    public static String adminLogin(Router router) {
        JsonObject credentials = new JsonObject();
        credentials.addProperty("username", ADMIN_USER);
        credentials.addProperty("password", ADMIN_PASSWORD);
        Message.Response response = call(router, Command.ADMIN_LOGIN, credentials, null);
        if (!response.success()) {
            throw new IllegalStateException("Admin login failed: " + response.code());
        }
        return response.payload().get("sessionToken").getAsString();
    }

    public static JsonObject registrationPayload(String name, String phone, String email,
                                                 JsonObject... companions) {
        JsonObject payload = new JsonObject();
        payload.addProperty("name", name);
        payload.addProperty("phone", phone);
        payload.addProperty("email", email);
        JsonArray companionArray = new JsonArray();
        for (JsonObject companion : companions) {
            companionArray.add(companion);
        }
        payload.add("companions", companionArray);
        JsonObject proof = new JsonObject();
        proof.addProperty("data", Base64.getEncoder().encodeToString(jpegBytes()));
        proof.addProperty("fileName", "proof.jpg");
        proof.addProperty("mimeType", "image/jpeg");
        payload.add("paymentProof", proof);
        return payload;
    }

    public static JsonObject companion(String name, String email) {
        JsonObject companion = new JsonObject();
        companion.addProperty("name", name);
        companion.addProperty("email", email);
        return companion;
    }

    public static byte[] jpegBytes() {
        try {
            BufferedImage image = new BufferedImage(120, 90, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            try {
                graphics.setColor(new Color(30, 120, 200));
                graphics.fillRect(0, 0, 120, 90);
                graphics.setColor(Color.YELLOW);
                graphics.fillOval(20, 15, 70, 55);
            } finally {
                graphics.dispose();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "jpg", output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static List<String> lines(String... values) {
        List<String> list = new ArrayList<>();
        for (String value : values) {
            list.add(value);
        }
        return list;
    }
}
