package com.qrevent.common.protocol;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonCodecStrictObjectTest {

    private final JsonCodec codec = new JsonCodec();

    @Test
    void parseObjectAcceptsStrictJsonObject() {
        JsonObject object = codec.parseObject("{\"a\":1,\"b\":\"x\"}");
        assertEquals(1, object.get("a").getAsInt());
        assertEquals("x", object.get("b").getAsString());
    }

    @Test
    void parseObjectRejectsNonObjectTopLevelValues() {
        assertThrows(ProtocolException.class, () -> codec.parseObject("[]"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("[{\"a\":1}]"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("\"text\""));
        assertThrows(ProtocolException.class, () -> codec.parseObject("123"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("null"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("true"));
    }

    @Test
    void parseObjectRejectsTrailingContent() {
        ProtocolException ex = assertThrows(ProtocolException.class,
                () -> codec.parseObject("{\"a\":1} {\"b\":2}"));
        assertTrue(ex.getMessage().contains("trailing") || ex.getMessage().contains("Malformed"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("{\"a\":1}garbage"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("{\"a\":1}null"));
    }

    @Test
    void parseObjectRejectsNonStandardJsonSyntaxAndEmptyInput() {
        assertThrows(ProtocolException.class, () -> codec.parseObject("{a:1}"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("{'a':1}"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("{\"a\":1,}"));
        assertThrows(ProtocolException.class, () -> codec.parseObject("{\"a\":1 //comment\n}"));
        assertThrows(ProtocolException.class, () -> codec.parseObject(""));
        assertThrows(ProtocolException.class, () -> codec.parseObject("   "));
        assertThrows(ProtocolException.class, () -> codec.parseObject(null));
    }
}
