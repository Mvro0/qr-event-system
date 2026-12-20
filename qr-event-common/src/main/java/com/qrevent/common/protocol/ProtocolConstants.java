package com.qrevent.common.protocol;

/**
 * Shared constants for the QR Event System TCP protocol.
 */
public final class ProtocolConstants {

    /** Current protocol envelope version. */
    public static final int PROTOCOL_VERSION = 1;

    /** Size in bytes of the big-endian frame length prefix. */
    public static final int LENGTH_PREFIX_BYTES = 4;

    /** Maximum allowed JSON payload size in bytes (16 MiB). */
    public static final int MAX_FRAME_SIZE = 16 * 1024 * 1024;

    private ProtocolConstants() {
        // Constants only.
    }
}
