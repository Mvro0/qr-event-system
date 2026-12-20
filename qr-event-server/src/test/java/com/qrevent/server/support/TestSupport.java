package com.qrevent.server.support;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Command;
import com.qrevent.common.protocol.FrameCodec;
import com.qrevent.common.protocol.JsonCodec;
import com.qrevent.common.protocol.ProtocolConstants;
import com.qrevent.common.protocol.Response;
import com.qrevent.server.config.ServerConfig;
import com.qrevent.server.config.TlsServerConfig;
import com.qrevent.server.db.RegistrationWriteLock;
import com.qrevent.server.db.SchemaManager;
import com.qrevent.server.image.ImageProcessor;
import com.qrevent.server.image.PaymentProofProcessor;
import com.qrevent.server.security.AttendeeTokenGenerator;
import com.qrevent.server.security.RegistrationRateLimiter;
import com.qrevent.server.service.RegistrationService;
import com.qrevent.server.validation.RegistrationValidator;

import javax.imageio.ImageIO;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Shared test fixtures and helpers (test scope only).
 */
public final class TestSupport {

    public static final String KEYSTORE_PASSWORD = "changeit";
    public static final String SERVER_ALIAS = "qrevent-server";
    public static final JsonCodec JSON = new JsonCodec();

    private static byte[] cachedJpeg;
    private static byte[] cachedPng;

    private TestSupport() {
    }

    public static Path resourcePath(String absoluteResourcePath) {
        URL url = Objects.requireNonNull(TestSupport.class.getResource(absoluteResourcePath),
                "Missing test resource: " + absoluteResourcePath);
        try {
            return Path.of(url.toURI());
        } catch (Exception e) {
            throw new IllegalStateException("Unable to resolve test resource path: " + absoluteResourcePath, e);
        }
    }

    public static byte[] resourceBytes(String absoluteResourcePath) {
        try (InputStream input = Objects.requireNonNull(
                TestSupport.class.getResourceAsStream(absoluteResourcePath),
                "Missing test resource: " + absoluteResourcePath)) {
            return input.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read test resource: " + absoluteResourcePath, e);
        }
    }

    public static Path serverKeystorePath() {
        return resourcePath("/tls/server-keystore.p12");
    }

    public static Path mismatchKeystorePath() {
        return resourcePath("/tls/mismatch-keystore.p12");
    }

    public static TlsServerConfig tlsConfig(Path keystorePath, String... protocols) {
        List<String> protocolList = protocols == null || protocols.length == 0
                ? TlsServerConfig.DEFAULT_PROTOCOLS
                : List.of(protocols);
        return new TlsServerConfig(keystorePath, KEYSTORE_PASSWORD.toCharArray(), SERVER_ALIAS, protocolList);
    }

    public static TlsServerConfig testTlsConfig(String... protocols) {
        return tlsConfig(serverKeystorePath(), protocols);
    }

    public static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to allocate a free port", e);
        }
    }

    public static ServerConfig baseConfig(Path workDir, int port, TlsServerConfig tls) {
        Path data = workDir.resolve("data");
        return new ServerConfig(
                "127.0.0.1",
                port,
                data.resolve("event.db"),
                data.resolve("uploads"),
                data.resolve("logs"),
                data.resolve("backups"),
                "WARNING",
                tls);
    }

    public static ServerConfig initializedConfig(Path workDir, int port, TlsServerConfig tls) throws Exception {
        ServerConfig config = baseConfig(workDir, port, tls);
        SchemaManager.initializeNewDatabase(config.getDatabasePath());
        return config;
    }

    public static RegistrationService newRegistrationService(ServerConfig config, ImageProcessor imageProcessor) {
        return new RegistrationService(
                config,
                new RegistrationValidator(config.getMaxCompanions()),
                new PaymentProofProcessor(),
                imageProcessor,
                new RegistrationWriteLock(),
                new AttendeeTokenGenerator(),
                new RegistrationRateLimiter(
                        config.getRateLimitMaxAttempts(),
                        config.getRateLimitWindowSeconds(),
                        config.isRateLimitExemptLocalhost(),
                        config.getRateLimitMaxTrackedIps()));
    }

    public static synchronized byte[] jpegBytes() {
        if (cachedJpeg == null) {
            BufferedImage image = new BufferedImage(200, 150, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            try {
                g.setColor(new Color(20, 120, 220));
                g.fillRect(0, 0, 200, 150);
                g.setColor(new Color(250, 200, 10));
                g.fillOval(40, 30, 120, 90);
            } finally {
                g.dispose();
            }
            cachedJpeg = encode(image, "jpg");
        }
        return cachedJpeg.clone();
    }

    public static synchronized byte[] pngWithAlphaBytes() {
        if (cachedPng == null) {
            BufferedImage image = new BufferedImage(64, 48, BufferedImage.TYPE_INT_ARGB);
            // Left half fully transparent, right half opaque red.
            for (int y = 0; y < 48; y++) {
                for (int x = 0; x < 64; x++) {
                    image.setRGB(x, y, x < 32 ? 0x00000000 : 0xFFFF0000);
                }
            }
            cachedPng = encode(image, "png");
        }
        return cachedPng.clone();
    }

    public static byte[] webpBytes() {
        return resourceBytes("/fixtures/sample.webp");
    }

    public static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] encode(BufferedImage image, String format) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, format, output)) {
                throw new IllegalStateException("No ImageIO writer for " + format);
            }
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to encode test image", e);
        }
    }

    /**
     * Creates a PNG containing only the signature and an IHDR chunk with the
     * requested dimensions. ImageIO can read the dimensions without decoding
     * pixels, allowing header-limit tests to stay small in memory.
     */
    public static byte[] pngHeaderOnly(int width, int height) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
            writeInt(ihdr, 13); // IHDR length
            ihdr.write(new byte[]{'I', 'H', 'D', 'R'});
            writeInt(ihdr, width);
            writeInt(ihdr, height);
            ihdr.write(8); // bit depth
            ihdr.write(6); // color type RGBA
            ihdr.write(0); // compression
            ihdr.write(0); // filter
            ihdr.write(0); // interlace
            byte[] ihdrBytes = ihdr.toByteArray();
            out.write(ihdrBytes);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(ihdrBytes, 4, ihdrBytes.length - 4);
            writeInt(out, (int) crc.getValue());
            out.write(new byte[]{0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82});
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    public static JsonObject registrationPayload(String name,
                                                 String phone,
                                                 String email,
                                                 JsonObject... companions) {
        JsonObject payload = new JsonObject();
        payload.addProperty("name", name);
        payload.addProperty("phone", phone);
        payload.addProperty("email", email);
        JsonArray companionArray = new JsonArray();
        if (companions != null) {
            for (JsonObject companion : companions) {
                companionArray.add(companion);
            }
        }
        payload.add("companions", companionArray);
        JsonObject proof = new JsonObject();
        proof.addProperty("data", base64(jpegBytes()));
        proof.addProperty("fileName", "proof.jpg");
        proof.addProperty("mimeType", "image/jpeg");
        payload.add("paymentProof", proof);
        return payload;
    }

    public static JsonObject companion(String name, String email) {
        JsonObject object = new JsonObject();
        object.addProperty("name", name);
        object.addProperty("email", email);
        return object;
    }

    public static JsonObject envelope(Command command, String requestId, JsonObject payload) {
        JsonObject envelope = new JsonObject();
        envelope.addProperty("version", ProtocolConstants.PROTOCOL_VERSION);
        envelope.addProperty("requestId", requestId);
        envelope.addProperty("command", command.name());
        envelope.add("sessionToken", com.google.gson.JsonNull.INSTANCE);
        envelope.add("payload", payload == null ? new JsonObject() : payload);
        return envelope;
    }

    /**
     * Returns the UTF-8 JSON payload bytes of a request (without the 4-byte
     * length prefix), matching what {@code FrameCodec.readFrame()} returns.
     */
    public static byte[] frame(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] frame(byte[] jsonBytes) {
        return jsonBytes.clone();
    }

    public static byte[] frame(JsonObject envelope) {
        return frame(JSON.toJson(envelope));
    }

    /**
     * Builds the raw wire bytes for a frame (4-byte big-endian length followed
     * by the payload). Used for low-level transport tests that write directly
     * to the socket stream.
     */
    public static byte[] wireFrame(byte[] payload) {
        byte[] frame = new byte[4 + payload.length];
        frame[0] = (byte) (payload.length >>> 24);
        frame[1] = (byte) (payload.length >>> 16);
        frame[2] = (byte) (payload.length >>> 8);
        frame[3] = (byte) payload.length;
        System.arraycopy(payload, 0, frame, 4, payload.length);
        return frame;
    }

    public static Response parseResponse(byte[] frameBytes) {
        return JSON.fromJson(new String(frameBytes, StandardCharsets.UTF_8), Response.class);
    }

    public static byte[] requestFrame(JsonObject envelope) {
        return frame(envelope);
    }

    public static SSLContext clientSslContext() throws Exception {
        KeyStore trustStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(resourcePath("/tls/client-truststore.p12"))) {
            trustStore.load(input, KEYSTORE_PASSWORD.toCharArray());
        }
        TrustManagerFactory trustManagerFactory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagerFactory.init(trustStore);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trustManagerFactory.getTrustManagers(), null);
        return context;
    }

    public static SSLSocket connectTls(int port, String[] protocols, boolean verifyHostname) throws Exception {
        return connectTls(port, "127.0.0.1", protocols, verifyHostname);
    }

    public static SSLSocket connectTls(int port,
                                       String host,
                                       String[] protocols,
                                       boolean verifyHostname) throws Exception {
        SSLSocket socket = (SSLSocket) clientSslContext().getSocketFactory().createSocket();
        if (protocols != null && protocols.length > 0) {
            socket.setEnabledProtocols(protocols);
        }
        if (verifyHostname) {
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(parameters);
        }
        socket.setSoTimeout(5000);
        socket.connect(new InetSocketAddress(host, port), 5000);
        socket.startHandshake();
        return socket;
    }

    public static FrameCodec codec(SSLSocket socket) throws IOException {
        return new FrameCodec(socket.getInputStream(), socket.getOutputStream());
    }

    public static Response sendAndReceive(FrameCodec codec, JsonObject envelope) throws IOException {
        codec.writeFrame(frame(envelope));
        return parseResponse(codec.readFrame());
    }

    public static boolean isClosedFrame(FrameCodec codec) {
        try {
            codec.readFrame();
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    public static byte[] decodeBase64(String value) {
        return Base64.getDecoder().decode(value);
    }

    public static BufferedImage readImage(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            BufferedImage image = ImageIO.read(input);
            if (image == null) {
                throw new IOException("Unreadable image: " + path);
            }
            return image;
        }
    }

    public static BufferedImage decodeImage(byte[] bytes) throws IOException {
        try (InputStream input = new ByteArrayInputStream(bytes)) {
            BufferedImage image = ImageIO.read(input);
            if (image == null) {
                throw new IOException("Unreadable image bytes");
            }
            return image;
        }
    }
}
