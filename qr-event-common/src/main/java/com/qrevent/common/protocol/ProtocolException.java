package com.qrevent.common.protocol;

/**
 * Raised when a frame or JSON payload violates the protocol.
 */
public class ProtocolException extends RuntimeException {

    public ProtocolException(String message) {
        super(message);
    }

    public ProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}
