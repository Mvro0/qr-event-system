package com.qrevent.server.image;

import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.service.ServiceException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentProofProcessorTest {

    private final PaymentProofProcessor processor = new PaymentProofProcessor();

    @Test
    void decodesCanonicalStandardBase64() throws Exception {
        byte[] raw = "hello payment proof".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(raw, processor.decode(Base64.getEncoder().encodeToString(raw)));
        assertArrayEquals(new byte[]{'a', 'b', 'c'}, processor.decode("YWJj"));
        assertArrayEquals(new byte[]{'a'}, processor.decode("YQ=="));
        assertArrayEquals(new byte[]{'a', 'b'}, processor.decode("YWI="));
    }

    @Test
    void rejectsMalformedOrNonCanonicalBase64() {
        assertValidationError("not base64!");
        assertValidationError("abc"); // length not multiple of 4
        assertValidationError("ab=="); // non-canonical trailing bits
        assertValidationError("YQ="); // incomplete padding
        assertValidationError("YQ===");
        assertValidationError(" YQ=="); // whitespace not allowed
        assertValidationError("YQ==\n");
        assertValidationError("YQ==YQ==");
        assertValidationError("_-AA"); // URL-safe alphabet not allowed
        assertValidationError("====");
        assertValidationError("");
        assertValidationError(null);
    }

    @Test
    void rejectsEncodedPayloadBeyondLimitBeforeDecoding() {
        String tooLong = "A".repeat(PaymentProofProcessor.MAX_ENCODED_LENGTH + 4);
        ServiceException ex = assertThrows(ServiceException.class, () -> processor.decode(tooLong));
        assertEquals(ResponseCode.PAYLOAD_TOO_LARGE, ex.getCode());
        assertTrue(ex.getMessage().contains("6 MiB"));
        assertEquals(PaymentProofProcessor.MAX_RAW_IMAGE_BYTES, 6 * 1024 * 1024);
        assertEquals(8_388_608, PaymentProofProcessor.MAX_ENCODED_LENGTH);
    }

    private void assertValidationError(String encoded) {
        ServiceException ex = assertThrows(ServiceException.class, () -> processor.decode(encoded));
        assertEquals(ResponseCode.VALIDATION_ERROR, ex.getCode());
    }
}
