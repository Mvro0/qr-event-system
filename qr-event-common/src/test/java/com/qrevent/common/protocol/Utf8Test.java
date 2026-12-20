package com.qrevent.common.protocol;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Utf8Test {

    @Test
    void decodesValidUtf8IncludingSupplementaryCharacters() {
        String text = "Ahmed \u0645\u0631\u062D\u0628\u0627 \uD83D\uDE00 caf\u00E9";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        assertEquals(text, Utf8.decodeStrict(bytes));
    }

    @Test
    void rejectsMalformedOverlongTruncatedAndSurrogateEncodings() {
        assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(new byte[]{(byte) 0xFF}));
        assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(new byte[]{(byte) 0xC0, (byte) 0xAF}));
        assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(new byte[]{(byte) 0xE2, (byte) 0x82}));
        assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(new byte[]{(byte) 0xED, (byte) 0xA0, (byte) 0x80}));
        assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(new byte[]{(byte) 0x80}));
    }

    @Test
    void rejectsNullAndDoesNotSubstituteReplacementCharacters() {
        ProtocolException nullEx = assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(null));
        assertTrue(nullEx.getMessage().contains("null"));

        byte[] invalid = new byte[]{'a', (byte) 0xFF, 'b'};
        assertThrows(ProtocolException.class, () -> Utf8.decodeStrict(invalid));
    }
}
