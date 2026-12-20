package com.qrevent.server.image;

import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.service.ServiceException;

import java.util.Base64;

/**
 * Strictly decodes the Base64 payment-proof payload.
 *
 * <p>Encoded size is checked before decoding, only canonical padded standard
 * Base64 is accepted, and decoded size is checked again. Client filename/MIME
 * metadata is never used for format detection or storage decisions.</p>
 */
public final class PaymentProofProcessor {

    public static final int MAX_RAW_IMAGE_BYTES = 6 * 1024 * 1024;
    public static final int MAX_ENCODED_LENGTH = ((MAX_RAW_IMAGE_BYTES + 2) / 3) * 4;

    private static final Base64.Encoder ENCODER = Base64.getEncoder();
    private static final Base64.Decoder DECODER = Base64.getDecoder();

    public byte[] decode(String encoded) throws ServiceException {
        if (encoded == null || encoded.isEmpty()) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Payment proof data is required");
        }
        if (encoded.length() > MAX_ENCODED_LENGTH) {
            throw new ServiceException(ResponseCode.PAYLOAD_TOO_LARGE,
                    "Payment proof exceeds the 6 MiB limit");
        }
        if (!isCanonicalBase64Shape(encoded)) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Invalid Base64 payment proof");
        }
        final byte[] decoded;
        try {
            decoded = DECODER.decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Invalid Base64 payment proof");
        }
        if (!ENCODER.encodeToString(decoded).equals(encoded)) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Invalid Base64 payment proof");
        }
        if (decoded.length == 0) {
            throw new ServiceException(ResponseCode.VALIDATION_ERROR, "Payment proof data is required");
        }
        if (decoded.length > MAX_RAW_IMAGE_BYTES) {
            throw new ServiceException(ResponseCode.PAYLOAD_TOO_LARGE,
                    "Payment proof exceeds the 6 MiB limit");
        }
        return decoded;
    }

    private static boolean isCanonicalBase64Shape(String encoded) {
        int length = encoded.length();
        if (length == 0 || length % 4 != 0) {
            return false;
        }
        int padding = 0;
        if (encoded.charAt(length - 1) == '=') {
            padding = 1;
            if (encoded.charAt(length - 2) == '=') {
                padding = 2;
            }
        }
        int dataEnd = length - padding;
        for (int i = 0; i < dataEnd; i++) {
            char c = encoded.charAt(i);
            boolean allowed = (c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '+'
                    || c == '/';
            if (!allowed) {
                return false;
            }
        }
        for (int i = dataEnd; i < length; i++) {
            if (encoded.charAt(i) != '=') {
                return false;
            }
        }
        return true;
    }
}
