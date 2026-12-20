package com.qrevent.server.image;

import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.service.ServiceException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Headless payment-proof image validation, normalization, and storage.
 *
 * <p>Supported input formats: JPEG, PNG, WebP (TwelveMonkeys ImageIO plugin).
 * Limits are enforced from image headers before pixel decoding. Output is an
 * RGB JPEG at quality 85 with a maximum size of 1800x1800, aspect ratio
 * preserved, stored under a generated UUID filename using CREATE_NEW.</p>
 */
public final class ImageProcessor {

    private static final Logger LOGGER = Logger.getLogger(ImageProcessor.class.getName());

    public static final int MAX_DIMENSION = 12_000;
    public static final long MAX_PIXELS = 40_000_000L;
    public static final int MAX_OUTPUT_DIMENSION = 1800;
    public static final float JPEG_QUALITY = 0.85f;

    private static final Set<String> ALLOWED_FORMATS = Set.of("jpeg", "jpg", "png", "webp");

    private final Path uploadsDir;
    private final Semaphore processingPermits;

    public ImageProcessor(Path uploadsDir, int maxConcurrent) throws IOException {
        Objects.requireNonNull(uploadsDir, "uploadsDir");
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrent must be at least 1");
        }
        this.uploadsDir = uploadsDir.toAbsolutePath().normalize();
        Files.createDirectories(this.uploadsDir);
        if (!Files.isDirectory(this.uploadsDir)) {
            throw new IOException("Uploads path is not a directory: " + this.uploadsDir);
        }
        this.processingPermits = new Semaphore(maxConcurrent, true);
    }

    public Path getUploadsDir() {
        return uploadsDir;
    }

    public int availablePermits() {
        return processingPermits.availablePermits();
    }

    /**
     * Validates, converts, and stores one payment proof.
     *
     * @return the generated stored filename (UUID hex + {@code .jpg})
     */
    public String processAndStore(byte[] rawBytes) throws ServiceException {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Payment proof image is empty");
        }
        if (rawBytes.length > PaymentProofProcessor.MAX_RAW_IMAGE_BYTES) {
            throw new ServiceException(ResponseCode.PAYLOAD_TOO_LARGE, "Payment proof exceeds the 6 MiB limit");
        }

        try {
            processingPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException(ResponseCode.SERVER_BUSY, "Server is busy, please try again");
        }
        try {
            byte[] jpeg = convertToJpeg(rawBytes);
            return storeNewFile(jpeg);
        } finally {
            processingPermits.release();
        }
    }

    /**
     * Deletes a stored payment proof only when its normalized path is confined
     * to the Java uploads directory.
     */
    public void deleteStored(String filename) {
        if (filename == null || filename.isBlank()) {
            return;
        }
        Path candidate = uploadsDir.resolve(filename).normalize();
        if (!candidate.startsWith(uploadsDir) || candidate.equals(uploadsDir)
                || candidate.getParent() == null || !candidate.getParent().equals(uploadsDir)) {
            LOGGER.log(Level.WARNING, "Refused to delete payment proof outside uploads directory");
            return;
        }
        try {
            Files.deleteIfExists(candidate);
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to delete stored payment proof: " + candidate.getFileName());
        }
    }

    private byte[] convertToJpeg(byte[] rawBytes) throws ServiceException {
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(new ByteArrayInputStream(rawBytes))) {
            if (imageInput == null) {
                throw invalidImage();
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                if (looksLikeKnownUnsupportedFormat(rawBytes)) {
                    throw new ServiceException(ResponseCode.UNSUPPORTED_MEDIA_TYPE,
                            "Unsupported image format (allowed: JPG, PNG, WebP)");
                }
                throw invalidImage();
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (format == null || !ALLOWED_FORMATS.contains(format.toLowerCase(Locale.ROOT))) {
                    throw new ServiceException(ResponseCode.UNSUPPORTED_MEDIA_TYPE,
                            "Unsupported image format (allowed: JPG, PNG, WebP)");
                }
                reader.setInput(imageInput, true, true);
                int width = readDimension(reader, true);
                int height = readDimension(reader, false);
                validateDimensions(width, height);

                BufferedImage source;
                try {
                    ImageReadParam readParam = reader.getDefaultReadParam();
                    source = reader.read(0, readParam);
                } catch (IOException | RuntimeException e) {
                    throw invalidImage();
                }
                if (source == null) {
                    throw invalidImage();
                }
                validateDimensions(source.getWidth(), source.getHeight());
                BufferedImage rgb = renderRgb(source);
                return encodeJpeg(rgb);
            } catch (ServiceException e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                throw invalidImage();
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw invalidImage();
        }
    }

    private static int readDimension(ImageReader reader, boolean width) throws ServiceException {
        try {
            return width ? reader.getWidth(0) : reader.getHeight(0);
        } catch (IOException | RuntimeException e) {
            throw invalidImage();
        }
    }

    private static void validateDimensions(int width, int height) throws ServiceException {
        if (width <= 0 || height <= 0) {
            throw invalidImage();
        }
        if (width > MAX_DIMENSION || height > MAX_DIMENSION) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR,
                    "Image dimensions exceed the " + MAX_DIMENSION + " pixel limit");
        }
        long pixels = (long) width * (long) height;
        if (pixels > MAX_PIXELS) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR,
                    "Image pixel count exceeds the " + (MAX_PIXELS / 1_000_000) + " megapixel limit");
        }
    }

    private static BufferedImage renderRgb(BufferedImage source) {
        int sourceWidth = source.getWidth();
        int sourceHeight = source.getHeight();
        int targetWidth = sourceWidth;
        int targetHeight = sourceHeight;
        if (sourceWidth > MAX_OUTPUT_DIMENSION || sourceHeight > MAX_OUTPUT_DIMENSION) {
            double scale = Math.min((double) MAX_OUTPUT_DIMENSION / sourceWidth,
                    (double) MAX_OUTPUT_DIMENSION / sourceHeight);
            targetWidth = Math.max(1, (int) Math.round(sourceWidth * scale));
            targetHeight = Math.max(1, (int) Math.round(sourceHeight * scale));
            targetWidth = Math.min(targetWidth, MAX_OUTPUT_DIMENSION);
            targetHeight = Math.min(targetHeight, MAX_OUTPUT_DIMENSION);
        }

        BufferedImage rgb = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgb.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, targetWidth, targetHeight);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    targetWidth == sourceWidth && targetHeight == sourceHeight
                            ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                            : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return rgb;
    }

    private static byte[] encodeJpeg(BufferedImage rgb) throws ServiceException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Image processor is unavailable");
        }
        ImageWriter writer = writers.next();
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(output);
            ImageWriteParam writeParam = writer.getDefaultWriteParam();
            writeParam.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            writeParam.setCompressionQuality(JPEG_QUALITY);
            writer.write(null, new IIOImage(rgb, null, null), writeParam);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException | RuntimeException e) {
            throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Failed to process payment proof image");
        } finally {
            writer.dispose();
        }
    }

    private String storeNewFile(byte[] jpeg) throws ServiceException {
        for (int attempt = 0; attempt < 3; attempt++) {
            String filename = UUID.randomUUID().toString().replace("-", "") + ".jpg";
            Path target = uploadsDir.resolve(filename).normalize();
            if (!target.startsWith(uploadsDir) || target.getParent() == null
                    || !target.getParent().equals(uploadsDir)) {
                throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Failed to store payment proof");
            }
            try {
                Files.write(target, jpeg, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                return filename;
            } catch (FileAlreadyExistsException e) {
                // Extremely unlikely UUID collision; try another generated name.
            } catch (IOException e) {
                try {
                    Files.deleteIfExists(target);
                } catch (IOException ignored) {
                    // Best-effort cleanup after a failed write.
                }
                throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Failed to store payment proof");
            }
        }
        throw new ServiceException(ResponseCode.INTERNAL_ERROR, "Failed to store payment proof");
    }

    /**
     * Recognizes common image containers that are not in the allowed set.
     * Unrecognized bytes are treated as corrupt/validation failures instead of
     * unsupported media types.
     */
    private static boolean looksLikeKnownUnsupportedFormat(byte[] bytes) {
        if (bytes == null || bytes.length < 4) {
            return false;
        }
        // GIF87a / GIF89a
        if (bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') {
            return true;
        }
        // BMP "BM"
        if (bytes[0] == 'B' && bytes[1] == 'M') {
            return true;
        }
        // TIFF little-endian "II*\0" or big-endian "MM\0*"
        if ((bytes[0] == 'I' && bytes[1] == 'I' && bytes[2] == 0x2A && bytes[3] == 0)
                || (bytes[0] == 'M' && bytes[1] == 'M' && bytes[2] == 0 && bytes[3] == 0x2A)) {
            return true;
        }
        // Windows ICO/CUR
        if (bytes.length >= 4 && bytes[0] == 0 && bytes[1] == 0 && (bytes[2] == 1 || bytes[2] == 2)
                && bytes[3] == 0) {
            return true;
        }
        // ISO Base Media (HEIC/HEIF/AVIF) with an "ftyp" box near the start.
        if (bytes.length >= 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') {
            return true;
        }
        return false;
    }

    private static ServiceException invalidImage() {
        return new ServiceException(ResponseCode.VALIDATION_ERROR,
                "Invalid or corrupt image (allowed: JPG, PNG, WebP)");
    }
}
