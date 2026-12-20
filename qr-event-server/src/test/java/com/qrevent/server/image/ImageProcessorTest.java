package com.qrevent.server.image;

import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.service.ServiceException;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageProcessorTest {

    private static final Pattern STORED_NAME = Pattern.compile("[0-9a-f]{32}\\.jpg");

    @TempDir
    Path tempDir;

    private ImageProcessor newProcessor(int maxConcurrent) throws Exception {
        return new ImageProcessor(tempDir.resolve("uploads"), maxConcurrent);
    }

    @Test
    void processesJpegIntoRgbJpegWithGeneratedUuidName() throws Exception {
        ImageProcessor processor = newProcessor(1);
        String filename = processor.processAndStore(TestSupport.jpegBytes());

        assertTrue(STORED_NAME.matcher(filename).matches(), "Unexpected filename: " + filename);
        Path stored = processor.getUploadsDir().resolve(filename);
        assertTrue(Files.isRegularFile(stored));
        assertTrue(Files.size(stored) > 0);

        byte[] bytes = Files.readAllBytes(stored);
        assertEquals((byte) 0xFF, bytes[0]);
        assertEquals((byte) 0xD8, bytes[1]);
        assertEquals("JPEG", readerFormat(stored));

        BufferedImage image = TestSupport.readImage(stored);
        assertEquals(200, image.getWidth());
        assertEquals(150, image.getHeight());
        assertFalse(image.getColorModel().hasAlpha());
        assertEquals(1, processor.availablePermits());
    }

    @Test
    void flattensTransparentPngAlphaOntoWhiteAndEncodesJpeg() throws Exception {
        ImageProcessor processor = newProcessor(1);
        String filename = processor.processAndStore(TestSupport.pngWithAlphaBytes());
        Path stored = processor.getUploadsDir().resolve(filename);

        assertEquals("JPEG", readerFormat(stored));
        BufferedImage image = TestSupport.readImage(stored);
        assertEquals(64, image.getWidth());
        assertEquals(48, image.getHeight());
        assertFalse(image.getColorModel().hasAlpha());

        Color transparentSide = new Color(image.getRGB(2, 2));
        assertTrue(transparentSide.getRed() > 235 && transparentSide.getGreen() > 235
                && transparentSide.getBlue() > 235, "Expected white background, got " + transparentSide);
        Color opaqueSide = new Color(image.getRGB(60, 2));
        assertTrue(opaqueSide.getRed() > 200 && opaqueSide.getGreen() < 60 && opaqueSide.getBlue() < 60,
                "Expected red foreground, got " + opaqueSide);
    }

    @Test
    void decodesRealWebpFixtureThroughImageIoPlugin() throws Exception {
        ImageProcessor processor = newProcessor(1);
        String filename = processor.processAndStore(TestSupport.webpBytes());

        Path stored = processor.getUploadsDir().resolve(filename);
        assertTrue(Files.isRegularFile(stored));
        assertEquals("JPEG", readerFormat(stored));
        BufferedImage image = TestSupport.readImage(stored);
        assertEquals(64, image.getWidth());
        assertEquals(48, image.getHeight());
    }

    @Test
    void downscalesOversizedImagesPreservingAspectRatio() throws Exception {
        ImageProcessor processor = newProcessor(1);
        BufferedImage wide = new BufferedImage(2400, 1200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = wide.createGraphics();
        try {
            g.setColor(new Color(10, 140, 80));
            g.fillRect(0, 0, 2400, 1200);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(wide, "jpg", output));

        String filename = processor.processAndStore(output.toByteArray());
        BufferedImage result = TestSupport.readImage(processor.getUploadsDir().resolve(filename));
        assertEquals(1800, result.getWidth());
        assertEquals(900, result.getHeight());

        BufferedImage tall = new BufferedImage(600, 2400, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream tallOutput = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(tall, "png", tallOutput));
        String tallName = processor.processAndStore(tallOutput.toByteArray());
        BufferedImage tallResult = TestSupport.readImage(processor.getUploadsDir().resolve(tallName));
        assertEquals(450, tallResult.getWidth());
        assertEquals(1800, tallResult.getHeight());
    }

    @Test
    void rejectsDimensionAndPixelCountLimitsFromHeaders() throws Exception {
        ImageProcessor processor = newProcessor(1);

        ServiceException dimension = assertThrows(ServiceException.class,
                () -> processor.processAndStore(TestSupport.pngHeaderOnly(12_001, 10)));
        assertEquals(ResponseCode.VALIDATION_ERROR, dimension.getCode());
        assertTrue(dimension.getMessage().contains("dimension"));

        ServiceException pixels = assertThrows(ServiceException.class,
                () -> processor.processAndStore(TestSupport.pngHeaderOnly(7_000, 6_000)));
        assertEquals(ResponseCode.VALIDATION_ERROR, pixels.getCode());
        assertTrue(pixels.getMessage().contains("megapixel"));

        assertEquals(0, Files.list(processor.getUploadsDir()).count());
        assertEquals(1, processor.availablePermits());
    }

    @Test
    void rejectsCorruptUnsupportedAndOversizedDataWithoutStoringFiles() throws Exception {
        ImageProcessor processor = newProcessor(1);

        assertCode(ResponseCode.VALIDATION_ERROR,
                () -> processor.processAndStore("not an image at all".getBytes()));
        assertCode(ResponseCode.VALIDATION_ERROR, () -> processor.processAndStore(new byte[]{(byte) 0xFF, (byte) 0xD8}));
        assertCode(ResponseCode.VALIDATION_ERROR, () -> processor.processAndStore(new byte[0]));
        assertCode(ResponseCode.VALIDATION_ERROR, () -> processor.processAndStore(null));

        byte[] gif = new byte[]{'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0, ';'};
        assertCode(ResponseCode.UNSUPPORTED_MEDIA_TYPE, () -> processor.processAndStore(gif));
        byte[] bmp = new byte[]{'B', 'M', 0, 0, 0, 0};
        assertCode(ResponseCode.UNSUPPORTED_MEDIA_TYPE, () -> processor.processAndStore(bmp));

        byte[] oversized = new byte[PaymentProofProcessor.MAX_RAW_IMAGE_BYTES + 1];
        assertCode(ResponseCode.PAYLOAD_TOO_LARGE, () -> processor.processAndStore(oversized));

        assertEquals(0, Files.list(processor.getUploadsDir()).count());
        assertEquals(1, processor.availablePermits());
    }

    @Test
    void generatedNamesAreDistinctAndExistingFilesAreNeverOverwritten() throws Exception {
        ImageProcessor processor = newProcessor(1);
        String first = processor.processAndStore(TestSupport.jpegBytes());
        String second = processor.processAndStore(TestSupport.jpegBytes());
        assertNotEquals(first, second);
        assertTrue(Files.isRegularFile(processor.getUploadsDir().resolve(first)));
        assertTrue(Files.isRegularFile(processor.getUploadsDir().resolve(second)));
    }

    @Test
    void deleteStoredIsConfinedToUploadsDirectory() throws Exception {
        ImageProcessor processor = newProcessor(1);
        Path outside = tempDir.resolve("outside.jpg");
        Files.writeString(outside, "keep me");
        Path nested = processor.getUploadsDir().resolve("nested");
        Files.createDirectories(nested);
        Path nestedFile = nested.resolve("x.jpg");
        Files.writeString(nestedFile, "keep me too");

        processor.deleteStored("../outside.jpg");
        processor.deleteStored("..\\outside.jpg");
        processor.deleteStored("nested/x.jpg");
        processor.deleteStored(outside.toAbsolutePath().toString());
        assertTrue(Files.exists(outside));
        assertTrue(Files.exists(nestedFile));

        String stored = processor.processAndStore(TestSupport.jpegBytes());
        Path storedPath = processor.getUploadsDir().resolve(stored);
        assertTrue(Files.exists(storedPath));
        processor.deleteStored(stored);
        assertFalse(Files.exists(storedPath));
        processor.deleteStored(stored); // idempotent
        processor.deleteStored(null);
        processor.deleteStored("  ");
    }

    @Test
    void boundedSemaphoreAllowsConcurrentProcessingAndRestoresPermits() throws Exception {
        ImageProcessor processor = newProcessor(1);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Callable<String>> tasks = List.of(
                    () -> processor.processAndStore(TestSupport.jpegBytes()),
                    () -> processor.processAndStore(TestSupport.pngWithAlphaBytes()),
                    () -> processor.processAndStore(TestSupport.webpBytes()),
                    () -> processor.processAndStore(TestSupport.jpegBytes()));
            List<Future<String>> futures = executor.invokeAll(tasks);
            for (Future<String> future : futures) {
                String filename = future.get();
                assertTrue(STORED_NAME.matcher(filename).matches());
                assertTrue(Files.isRegularFile(processor.getUploadsDir().resolve(filename)));
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, processor.availablePermits());
    }

    private static String readerFormat(Path file) throws Exception {
        try (ImageInputStream input = ImageIO.createImageInputStream(file.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            assertTrue(readers.hasNext());
            var reader = readers.next();
            try {
                return reader.getFormatName().toUpperCase();
            } finally {
                reader.dispose();
            }
        }
    }

    private static void assertCode(ResponseCode expected, Callable<String> action) {
        ServiceException ex = assertThrows(ServiceException.class, action::call);
        assertEquals(expected, ex.getCode());
    }
}
