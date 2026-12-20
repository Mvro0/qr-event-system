package com.qrevent.common.protocol;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Strict UTF-8 decoding helpers for protocol payloads.
 */
public final class Utf8 {

    private Utf8() {
        // Utility class.
    }

    /**
     * Decodes bytes as UTF-8, rejecting malformed, overlong, and truncated
     * sequences instead of substituting replacement characters.
     *
     * @throws ProtocolException if the bytes are not valid UTF-8
     */
    public static String decodeStrict(byte[] bytes) {
        if (bytes == null) {
            throw new ProtocolException("UTF-8 payload must not be null");
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer decoded = decoder.decode(ByteBuffer.wrap(bytes));
            return decoded.toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException("Invalid UTF-8 in protocol payload", e);
        }
    }
}
