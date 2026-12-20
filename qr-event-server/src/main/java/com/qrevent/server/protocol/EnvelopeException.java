package com.qrevent.server.protocol;

import com.qrevent.common.protocol.ResponseCode;

import java.util.Objects;

/**
 * Safe envelope-level failure with the request id to echo (or {@code null}).
 */
public final class EnvelopeException extends Exception {

    private final String requestId;
    private final ResponseCode code;

    public EnvelopeException(String requestId, ResponseCode code, String message) {
        super(message);
        this.requestId = requestId;
        this.code = Objects.requireNonNull(code, "code");
    }

    public String getRequestId() {
        return requestId;
    }

    public ResponseCode getCode() {
        return code;
    }
}
