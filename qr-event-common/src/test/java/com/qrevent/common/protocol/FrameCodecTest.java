package com.qrevent.common.protocol;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrameCodecTest {

    private static final byte[] JSON_ONE = "{\"requestId\":\"1\"}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] JSON_TWO = "{\"requestId\":\"2\"}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] JSON_THREE = "{\"requestId\":\"3\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void roundTripSingleFrame() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FrameCodec writer = new FrameCodec(InputStream.nullInputStream(), out);
        writer.writeFrame(JSON_ONE);

        byte[] encoded = out.toByteArray();
        assertEquals(4 + JSON_ONE.length, encoded.length);
        assertEquals(0, encoded[0]);
        assertEquals(0, encoded[1]);
        assertEquals(0, encoded[2]);
        assertEquals(JSON_ONE.length, encoded[3] & 0xFF);

        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(encoded), OutputStream.nullOutputStream());
        assertArrayEquals(JSON_ONE, reader.readFrame());
    }

    @Test
    void readsMultipleConsecutiveFrames() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FrameCodec writer = new FrameCodec(InputStream.nullInputStream(), out);
        writer.writeFrame(JSON_ONE);
        writer.writeFrame(JSON_TWO);
        writer.writeFrame(JSON_THREE);

        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(out.toByteArray()), OutputStream.nullOutputStream());
        assertArrayEquals(JSON_ONE, reader.readFrame());
        assertArrayEquals(JSON_TWO, reader.readFrame());
        assertArrayEquals(JSON_THREE, reader.readFrame());
        assertThrows(EOFException.class, reader::readFrame);
    }

    @Test
    void readsFramesCorrectlyWhenStreamReturnsOneByteAtATime() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FrameCodec writer = new FrameCodec(InputStream.nullInputStream(), out);
        writer.writeFrame(JSON_ONE);
        writer.writeFrame(JSON_TWO);

        InputStream slow = new OneByteAtATimeInputStream(out.toByteArray());
        FrameCodec reader = new FrameCodec(slow, OutputStream.nullOutputStream());
        assertArrayEquals(JSON_ONE, reader.readFrame());
        assertArrayEquals(JSON_TWO, reader.readFrame());
    }

    @Test
    void rejectsNegativeFrameLengthBeforeReadingPayload() {
        byte[] header = header(-1);
        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(header), OutputStream.nullOutputStream());
        ProtocolException ex = assertThrows(ProtocolException.class, reader::readFrame);
        assertTrue(ex.getMessage().contains("negative"));
    }

    @Test
    void rejectsZeroFrameLength() {
        byte[] header = header(0);
        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(header), OutputStream.nullOutputStream());
        ProtocolException ex = assertThrows(ProtocolException.class, reader::readFrame);
        assertTrue(ex.getMessage().contains("0"));
    }

    @Test
    void rejectsOversizedFrameLengthBeforeAllocatingPayload() {
        byte[] header = header(ProtocolConstants.MAX_FRAME_SIZE + 1);
        // No payload bytes follow the header. A ProtocolException proves the
        // length was rejected before attempting to read/allocate the payload.
        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(header), OutputStream.nullOutputStream());
        ProtocolException ex = assertThrows(ProtocolException.class, reader::readFrame);
        assertTrue(ex.getMessage().contains("exceeds maximum"));
    }

    @Test
    void rejectsWritingNullEmptyAndOversizedPayloads() {
        FrameCodec writer = new FrameCodec(InputStream.nullInputStream(), new ByteArrayOutputStream());

        assertThrows(ProtocolException.class, () -> writer.writeFrame(null));
        assertThrows(ProtocolException.class, () -> writer.writeFrame(new byte[0]));
        assertThrows(ProtocolException.class,
                () -> writer.writeFrame(new byte[ProtocolConstants.MAX_FRAME_SIZE + 1]));
    }

    @Test
    void throwsEofExceptionForCleanEndOfStream() {
        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(new byte[0]), OutputStream.nullOutputStream());
        assertThrows(EOFException.class, reader::readFrame);
    }

    @Test
    void throwsEofExceptionForTruncatedHeader() {
        byte[] truncatedHeader = new byte[]{0, 0};
        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(truncatedHeader), OutputStream.nullOutputStream());
        EOFException ex = assertThrows(EOFException.class, reader::readFrame);
        assertTrue(ex.getMessage().contains("Truncated frame header"));
    }

    @Test
    void throwsEofExceptionForTruncatedPayload() {
        byte[] header = header(5);
        byte[] truncatedFrame = new byte[]{header[0], header[1], header[2], header[3], 'a', 'b'};
        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(truncatedFrame), OutputStream.nullOutputStream());
        EOFException ex = assertThrows(EOFException.class, reader::readFrame);
        assertTrue(ex.getMessage().contains("Truncated frame payload"));
    }

    @Test
    void malformedJsonFrameIsRejectedByJsonCodec() throws IOException {
        byte[] malformedJson = "{not valid json".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FrameCodec writer = new FrameCodec(InputStream.nullInputStream(), out);
        writer.writeFrame(malformedJson);

        FrameCodec reader = new FrameCodec(new ByteArrayInputStream(out.toByteArray()), OutputStream.nullOutputStream());
        byte[] payload = reader.readFrame();
        String json = new String(payload, StandardCharsets.UTF_8);

        JsonCodec codec = new JsonCodec();
        assertThrows(ProtocolException.class, () -> codec.fromJson(json, Request.class));
    }

    private static byte[] header(int length) {
        return new byte[]{
                (byte) (length >>> 24),
                (byte) (length >>> 16),
                (byte) (length >>> 8),
                (byte) length
        };
    }

    /**
     * Simulates a slow network stream that returns at most one byte per read.
     */
    private static final class OneByteAtATimeInputStream extends InputStream {

        private final byte[] data;
        private int position;

        private OneByteAtATimeInputStream(byte[] data) {
            this.data = data;
        }

        @Override
        public int read() {
            if (position >= data.length) {
                return -1;
            }
            return data[position++] & 0xFF;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            if (length == 0) {
                return 0;
            }
            if (position >= data.length) {
                return -1;
            }
            buffer[offset] = data[position++];
            return 1;
        }
    }
}
