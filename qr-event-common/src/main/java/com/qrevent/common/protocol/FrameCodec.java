package com.qrevent.common.protocol;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;

/**
 * Reads and writes length-prefixed protocol frames.
 *
 * <p>Wire format: a 4-byte big-endian payload length followed by that many
 * bytes of UTF-8 JSON. Empty frames are not valid.</p>
 *
 * <p>A codec instance is bound to one input/output stream pair and is not
 * thread-safe; confine each instance to a single connection or thread.</p>
 */
public final class FrameCodec {

    private final InputStream input;
    private final OutputStream output;

    public FrameCodec(InputStream input, OutputStream output) {
        this.input = Objects.requireNonNull(input, "input");
        this.output = Objects.requireNonNull(output, "output");
    }

    /**
     * Writes one frame. The payload must not be null, empty, or larger than
     * {@link ProtocolConstants#MAX_FRAME_SIZE}.
     */
    public void writeFrame(byte[] payload) throws IOException {
        if (payload == null) {
            throw new ProtocolException("Frame payload must not be null");
        }
        if (payload.length == 0) {
            throw new ProtocolException("Frame payload must not be empty");
        }
        if (payload.length > ProtocolConstants.MAX_FRAME_SIZE) {
            throw new ProtocolException("Frame payload length " + payload.length
                    + " exceeds maximum " + ProtocolConstants.MAX_FRAME_SIZE + " bytes");
        }

        byte[] header = new byte[ProtocolConstants.LENGTH_PREFIX_BYTES];
        header[0] = (byte) (payload.length >>> 24);
        header[1] = (byte) (payload.length >>> 16);
        header[2] = (byte) (payload.length >>> 8);
        header[3] = (byte) payload.length;

        output.write(header);
        output.write(payload);
        output.flush();
    }

    /**
     * Reads one frame.
     *
     * @return the payload bytes
     * @throws EOFException      when the stream ends before a complete frame
     * @throws ProtocolException when the declared length is zero, negative,
     *                           or exceeds the maximum frame size
     * @throws IOException       when the underlying stream fails
     */
    public byte[] readFrame() throws IOException {
        byte[] header = new byte[ProtocolConstants.LENGTH_PREFIX_BYTES];
        int headerBytes = readUpTo(header, 0, header.length);
        if (headerBytes == 0) {
            throw new EOFException("End of stream reached at frame boundary");
        }
        if (headerBytes < header.length) {
            throw new EOFException("Truncated frame header: expected "
                    + header.length + " bytes, got " + headerBytes);
        }

        int length = ((header[0] & 0xFF) << 24)
                | ((header[1] & 0xFF) << 16)
                | ((header[2] & 0xFF) << 8)
                | (header[3] & 0xFF);

        if (length < 0) {
            throw new ProtocolException("Invalid frame length: negative value " + length);
        }
        if (length == 0) {
            throw new ProtocolException("Invalid frame length: 0 (empty frames are not allowed)");
        }
        if (length > ProtocolConstants.MAX_FRAME_SIZE) {
            throw new ProtocolException("Invalid frame length: " + length
                    + " exceeds maximum " + ProtocolConstants.MAX_FRAME_SIZE + " bytes");
        }

        // Allocate only after the length has been validated.
        byte[] payload = new byte[length];
        int payloadBytes = readUpTo(payload, 0, length);
        if (payloadBytes < length) {
            throw new EOFException("Truncated frame payload: expected "
                    + length + " bytes, got " + payloadBytes);
        }
        return payload;
    }

    private int readUpTo(byte[] buffer, int offset, int length) throws IOException {
        int total = 0;
        while (total < length) {
            int read = input.read(buffer, offset + total, length - total);
            if (read < 0) {
                break;
            }
            if (read == 0) {
                int single = input.read();
                if (single < 0) {
                    break;
                }
                buffer[offset + total] = (byte) single;
                total++;
            } else {
                total += read;
            }
        }
        return total;
    }
}
