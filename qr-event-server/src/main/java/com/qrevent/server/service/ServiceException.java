package com.qrevent.server.service;

import com.qrevent.common.protocol.ResponseCode;

import java.util.Objects;

/**
 * Expected, safe command failure mapped to a protocol error response.
 *
 * <p>Messages must be safe for clients and must never contain registered email
 * addresses, payment data, SQL statements, paths, or secrets.</p>
 */
public final class ServiceException extends Exception {

    private final ResponseCode code;

    public ServiceException(ResponseCode code, String safeMessage) {
        super(safeMessage);
        this.code = validateCode(code);
    }

    public ServiceException(ResponseCode code, String safeMessage, Throwable cause) {
        super(safeMessage, cause);
        this.code = validateCode(code);
    }

    private static ResponseCode validateCode(ResponseCode code) {
        Objects.requireNonNull(code, "code");
        if (code == ResponseCode.OK) {
            throw new IllegalArgumentException("ServiceException requires a non-OK response code");
        }
        return code;
    }

    public ResponseCode getCode() {
        return code;
    }
}
