package com.qrevent.common.protocol;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonCodecTest {

    private final JsonCodec codec = new JsonCodec();

    @Test
    void requestRoundTripPreservesEnvelopeFields() {
        JsonObject payload = new JsonObject();
        payload.addProperty("name", "Ahmed Ali");
        payload.addProperty("message", "مرحبا");

        Request request = new Request("req-1", Command.REGISTER, null, payload);
        String json = codec.toJson(request);

        assertTrue(json.contains("\"sessionToken\":null"));
        assertTrue(json.contains("\"command\":\"REGISTER\""));
        assertTrue(json.contains("مرحبا"));

        Request decoded = codec.fromJson(json, Request.class);
        assertEquals(ProtocolConstants.PROTOCOL_VERSION, decoded.getVersion());
        assertEquals("req-1", decoded.getRequestId());
        assertEquals(Command.REGISTER, decoded.getCommand());
        assertNull(decoded.getSessionToken());
        assertEquals("Ahmed Ali", decoded.getPayload().get("name").getAsString());
        assertEquals("مرحبا", decoded.getPayload().get("message").getAsString());
    }

    @Test
    void responseRoundTripForSuccessAndError() {
        JsonObject payload = new JsonObject();
        payload.addProperty("registrationId", 42);

        Response ok = Response.ok("req-2", payload);
        Response decodedOk = codec.fromJson(codec.toJson(ok), Response.class);
        assertTrue(decodedOk.isSuccess());
        assertEquals(ResponseCode.OK, decodedOk.getCode());
        assertEquals("OK", decodedOk.getMessage());
        assertEquals(42, decodedOk.getPayload().get("registrationId").getAsInt());

        Response error = Response.error("req-3", ResponseCode.VALIDATION_ERROR, "Invalid phone number");
        Response decodedError = codec.fromJson(codec.toJson(error), Response.class);
        assertFalse(decodedError.isSuccess());
        assertEquals(ResponseCode.VALIDATION_ERROR, decodedError.getCode());
        assertEquals("Invalid phone number", decodedError.getMessage());
    }

    @Test
    void errorFactoryRejectsNullAndOkCodes() {
        assertThrows(IllegalArgumentException.class,
                () -> Response.error("req", null, "message"));
        assertThrows(IllegalArgumentException.class,
                () -> Response.error("req", ResponseCode.OK, "message"));
    }

    @Test
    void rejectsMalformedJson() {
        ProtocolException ex = assertThrows(ProtocolException.class,
                () -> codec.fromJson("{not valid", Request.class));
        assertTrue(ex.getMessage().startsWith("Malformed JSON"));
    }

    @Test
    void rejectsNonStandardJsonSyntax() {
        assertThrows(ProtocolException.class,
                () -> codec.fromJson("{command: REGISTER}", Request.class));
        assertThrows(ProtocolException.class,
                () -> codec.fromJson("{'command':'REGISTER'}", Request.class));
        assertThrows(ProtocolException.class,
                () -> codec.fromJson("{\"command\":\"REGISTER\",}", Request.class));
    }

    @Test
    void rejectsEmptyBlankAndNullJson() {
        assertThrows(ProtocolException.class, () -> codec.fromJson("", Request.class));
        assertThrows(ProtocolException.class, () -> codec.fromJson("   ", Request.class));
        assertThrows(ProtocolException.class, () -> codec.fromJson(null, Request.class));
        assertThrows(ProtocolException.class, () -> codec.fromJson("null", Request.class));
    }
}
