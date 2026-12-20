package com.qrevent.server.protocol;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.qrevent.common.protocol.Command;
import com.qrevent.common.protocol.JsonCodec;
import com.qrevent.common.protocol.ProtocolConstants;
import com.qrevent.common.protocol.Response;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.handler.PingHandler;
import com.qrevent.server.service.ServiceException;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolEnvelopeTest {

    private final JsonCodec jsonCodec = new JsonCodec();
    private final RequestParser parser = new RequestParser(jsonCodec);

    @Test
    void parsesValidEnvelopeAndDefaults() throws Exception {
        JsonObject envelope = TestSupport.envelope(Command.PING, "req-1", new JsonObject());
        envelope.addProperty("sessionToken", "session-value");
        ParsedRequest parsed = parser.parse(TestSupport.frame(envelope));
        assertEquals("req-1", parsed.requestId());
        assertEquals(Command.PING, parsed.command());
        assertEquals("session-value", parsed.sessionToken());
        assertTrue(parsed.payload().isJsonObject());

        JsonObject minimal = new JsonObject();
        minimal.addProperty("version", ProtocolConstants.PROTOCOL_VERSION);
        minimal.addProperty("requestId", "req-2");
        minimal.addProperty("command", "GET_PUBLIC_CONFIG");
        ParsedRequest minimalParsed = parser.parse(TestSupport.frame(minimal));
        assertEquals(Command.GET_PUBLIC_CONFIG, minimalParsed.command());
        assertNull(minimalParsed.sessionToken());
        assertEquals(0, minimalParsed.payload().size());
    }

    @Test
    void rejectsInvalidUtf8MalformedJsonAndNonObjectTopLevel() {
        assertEnvelopeError(new byte[]{(byte) 0xFF, (byte) 0xFE}, null, ResponseCode.PROTOCOL_ERROR);
        assertEnvelopeError("{\"version\":1".getBytes(StandardCharsets.UTF_8), null, ResponseCode.PROTOCOL_ERROR);
        assertEnvelopeError("".getBytes(StandardCharsets.UTF_8), null, ResponseCode.PROTOCOL_ERROR);
        assertEnvelopeError("[]".getBytes(StandardCharsets.UTF_8), null, ResponseCode.PROTOCOL_ERROR);
        assertEnvelopeError("\"string\"".getBytes(StandardCharsets.UTF_8), null, ResponseCode.PROTOCOL_ERROR);
        assertEnvelopeError("{version:1}".getBytes(StandardCharsets.UTF_8), null, ResponseCode.PROTOCOL_ERROR);
    }

    @Test
    void validatesVersionAndEchoesValidRequestIdOnProtocolErrors() {
        JsonObject missingVersion = TestSupport.envelope(Command.PING, "req-version-missing", new JsonObject());
        missingVersion.remove("version");
        assertEnvelopeError(missingVersion, "req-version-missing", ResponseCode.PROTOCOL_ERROR);

        JsonObject stringVersion = TestSupport.envelope(Command.PING, "req-version-string", new JsonObject());
        stringVersion.addProperty("version", "1");
        assertEnvelopeError(stringVersion, "req-version-string", ResponseCode.PROTOCOL_ERROR);

        JsonObject wrongVersion = TestSupport.envelope(Command.PING, "req-version-2", new JsonObject());
        wrongVersion.addProperty("version", 2);
        assertEnvelopeError(wrongVersion, "req-version-2", ResponseCode.PROTOCOL_ERROR);

        JsonObject fractionVersion = TestSupport.envelope(Command.PING, "req-version-frac", new JsonObject());
        fractionVersion.addProperty("version", 1.5);
        assertEnvelopeError(fractionVersion, "req-version-frac", ResponseCode.PROTOCOL_ERROR);

        JsonObject nullVersion = TestSupport.envelope(Command.PING, "req-version-null", new JsonObject());
        nullVersion.add("version", JsonNull.INSTANCE);
        assertEnvelopeError(nullVersion, "req-version-null", ResponseCode.PROTOCOL_ERROR);
    }

    @Test
    void validatesRequestIdLengthAndType() {
        for (String requestId : new String[]{"", "   "}) {
            JsonObject envelope = TestSupport.envelope(Command.PING, requestId, new JsonObject());
            assertEnvelopeError(envelope, null, ResponseCode.PROTOCOL_ERROR);
        }
        JsonObject missing = TestSupport.envelope(Command.PING, "x", new JsonObject());
        missing.remove("requestId");
        assertEnvelopeError(missing, null, ResponseCode.PROTOCOL_ERROR);

        JsonObject numeric = TestSupport.envelope(Command.PING, "x", new JsonObject());
        numeric.addProperty("requestId", 42);
        assertEnvelopeError(numeric, null, ResponseCode.PROTOCOL_ERROR);

        JsonObject nullId = TestSupport.envelope(Command.PING, "x", new JsonObject());
        nullId.add("requestId", JsonNull.INSTANCE);
        assertEnvelopeError(nullId, null, ResponseCode.PROTOCOL_ERROR);

        JsonObject tooLong = TestSupport.envelope(Command.PING, "a".repeat(129), new JsonObject());
        assertEnvelopeError(tooLong, null, ResponseCode.PROTOCOL_ERROR);

        JsonObject maxLength = TestSupport.envelope(Command.PING, "a".repeat(128), new JsonObject());
        try {
            assertEquals("a".repeat(128), parser.parse(TestSupport.frame(maxLength)).requestId());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void validatesCommandEnvelopeTypesAndUnknownCommands() {
        JsonObject missing = TestSupport.envelope(Command.PING, "req-cmd-missing", new JsonObject());
        missing.remove("command");
        assertEnvelopeError(missing, "req-cmd-missing", ResponseCode.PROTOCOL_ERROR);

        JsonObject nullCommand = TestSupport.envelope(Command.PING, "req-cmd-null", new JsonObject());
        nullCommand.add("command", JsonNull.INSTANCE);
        assertEnvelopeError(nullCommand, "req-cmd-null", ResponseCode.PROTOCOL_ERROR);

        JsonObject numericCommand = TestSupport.envelope(Command.PING, "req-cmd-number", new JsonObject());
        numericCommand.addProperty("command", 7);
        assertEnvelopeError(numericCommand, "req-cmd-number", ResponseCode.PROTOCOL_ERROR);

        assertEnvelopeError(TestSupport.envelope(Command.PING, "req-unknown", new JsonObject())
                .toString().replace("PING", "DOES_NOT_EXIST"), "req-unknown", ResponseCode.UNKNOWN_COMMAND);
        assertEnvelopeError(TestSupport.envelope(Command.PING, "req-empty", new JsonObject())
                .toString().replace("PING", ""), "req-empty", ResponseCode.UNKNOWN_COMMAND);
        assertEnvelopeError(TestSupport.envelope(Command.PING, "req-lower", new JsonObject())
                .toString().replace("PING", "ping"), "req-lower", ResponseCode.UNKNOWN_COMMAND);
    }

    @Test
    void validatesPayloadAndSessionTokenTypes() {
        JsonObject arrayPayload = TestSupport.envelope(Command.PING, "req-payload-array", new JsonObject());
        arrayPayload.add("payload", new JsonArray());
        assertEnvelopeError(arrayPayload, "req-payload-array", ResponseCode.PROTOCOL_ERROR);

        JsonObject stringPayload = TestSupport.envelope(Command.PING, "req-payload-string", new JsonObject());
        stringPayload.addProperty("payload", "text");
        assertEnvelopeError(stringPayload, "req-payload-string", ResponseCode.PROTOCOL_ERROR);

        JsonObject nullPayload = TestSupport.envelope(Command.PING, "req-payload-null", new JsonObject());
        nullPayload.add("payload", JsonNull.INSTANCE);
        assertEnvelopeError(nullPayload, "req-payload-null", ResponseCode.PROTOCOL_ERROR);

        JsonObject numericToken = TestSupport.envelope(Command.PING, "req-token-number", new JsonObject());
        numericToken.addProperty("sessionToken", 12);
        assertEnvelopeError(numericToken, "req-token-number", ResponseCode.PROTOCOL_ERROR);

        JsonObject unknownWithBadPayload = new JsonObject();
        unknownWithBadPayload.addProperty("version", 1);
        unknownWithBadPayload.addProperty("requestId", "req-order");
        unknownWithBadPayload.addProperty("command", "NO_SUCH_COMMAND");
        unknownWithBadPayload.addProperty("payload", "not-an-object");
        assertEnvelopeError(unknownWithBadPayload, "req-order", ResponseCode.PROTOCOL_ERROR);
    }

    @Test
    void routerReturnsPingAndMapsUnknownUnimplementedAndServiceErrors() {
        EnumMap<Command, CommandHandler> handlers = new EnumMap<>(Command.class);
        handlers.put(Command.PING, new PingHandler());
        RequestRouter router = new RequestRouter(jsonCodec, parser, handlers);

        Response ping = router.handle(TestSupport.frame(
                TestSupport.envelope(Command.PING, "req-ping", new JsonObject())), "127.0.0.1");
        assertTrue(ping.isSuccess());
        assertEquals(ResponseCode.OK, ping.getCode());
        assertEquals(ProtocolConstants.PROTOCOL_VERSION, ping.getVersion());
        assertEquals("req-ping", ping.getRequestId());
        assertTrue(ping.getPayload().get("pong").getAsBoolean());

        Response unknown = router.handle(TestSupport.frame(
                TestSupport.envelope(Command.PING, "req-unknown", new JsonObject())
                        .toString().replace("PING", "NOPE")), "127.0.0.1");
        assertFalse(unknown.isSuccess());
        assertEquals(ResponseCode.UNKNOWN_COMMAND, unknown.getCode());
        assertEquals("req-unknown", unknown.getRequestId());

        Response unimplemented = router.handle(TestSupport.frame(
                TestSupport.envelope(Command.ADMIN_LOGIN, "req-admin", new JsonObject())), "127.0.0.1");
        assertFalse(unimplemented.isSuccess());
        assertEquals(ResponseCode.UNKNOWN_COMMAND, unimplemented.getCode());
        assertEquals("req-admin", unimplemented.getRequestId());

        Response malformed = router.handle("{bad".getBytes(StandardCharsets.UTF_8), "127.0.0.1");
        assertFalse(malformed.isSuccess());
        assertEquals(ResponseCode.PROTOCOL_ERROR, malformed.getCode());
        assertNull(malformed.getRequestId());

        JsonObject encoded = jsonCodec.parseObject(new String(router.encode(ping), StandardCharsets.UTF_8));
        assertEquals(1, encoded.get("version").getAsInt());
        assertTrue(encoded.get("success").getAsBoolean());
        assertEquals("OK", encoded.get("code").getAsString());
        assertTrue(encoded.has("requestId"));
        assertTrue(encoded.has("message"));
        assertTrue(encoded.getAsJsonObject("payload").get("pong").getAsBoolean());

        JsonObject errorEncoded = jsonCodec.parseObject(
                new String(router.encode(Response.error(null, ResponseCode.CONFLICT, "safe")), StandardCharsets.UTF_8));
        assertTrue(errorEncoded.has("requestId"));
        assertTrue(errorEncoded.get("requestId").isJsonNull());
        assertFalse(errorEncoded.has("sensitive"));
    }

    @Test
    void routerMapsServiceExceptionRuntimeFailureAndNullHandlerSafely() {
        EnumMap<Command, CommandHandler> handlers = new EnumMap<>(Command.class);
        handlers.put(Command.PING, (payload, context) -> {
            throw new ServiceException(ResponseCode.RATE_LIMITED, "Too many requests");
        });
        RequestRouter serviceRouter = new RequestRouter(jsonCodec, parser, handlers);
        Response limited = serviceRouter.handle(TestSupport.frame(
                TestSupport.envelope(Command.PING, "req-rate", new JsonObject())), "203.0.113.9");
        assertEquals(ResponseCode.RATE_LIMITED, limited.getCode());
        assertEquals("req-rate", limited.getRequestId());
        assertFalse(limited.isSuccess());

        Map<Command, CommandHandler> throwing = Map.of(Command.PING, (payload, context) -> {
            throw new IllegalStateException("secret detail that must not leak");
        });
        RequestRouter throwingRouter = new RequestRouter(jsonCodec, parser, throwing);
        Response internal = throwingRouter.handle(TestSupport.frame(
                TestSupport.envelope(Command.PING, "req-internal", new JsonObject())), "203.0.113.9");
        assertEquals(ResponseCode.INTERNAL_ERROR, internal.getCode());
        assertEquals("Internal server error", internal.getMessage());
        assertFalse(internal.getMessage().contains("secret detail"));

        Map<Command, CommandHandler> nullReturning = Map.of(Command.PING, (payload, context) -> null);
        RequestRouter nullRouter = new RequestRouter(jsonCodec, parser, nullReturning);
        Response nullResponse = nullRouter.handle(TestSupport.frame(
                TestSupport.envelope(Command.PING, "req-null", new JsonObject())), "203.0.113.9");
        assertEquals(ResponseCode.INTERNAL_ERROR, nullResponse.getCode());
    }

    @Test
    void routerUnhandledRuntimeErrorLogsSafeMessageWithoutExceptionDetails() {
        Map<Command, CommandHandler> handlers = Map.of(Command.PING, (payload, context) -> {
            throw new IllegalStateException("secret detail that must not leak");
        });
        RequestRouter router = new RequestRouter(jsonCodec, parser, handlers);

        Logger logger = Logger.getLogger(RequestRouter.class.getName());
        Level previousLevel = logger.getLevel();
        List<String> logs = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                StringBuilder text = new StringBuilder(String.valueOf(record.getMessage()));
                if (record.getThrown() != null) {
                    text.append(' ').append(record.getThrown());
                    if (record.getThrown().getMessage() != null) {
                        text.append(' ').append(record.getThrown().getMessage());
                    }
                }
                logs.add(text.toString());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.ALL);
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
        try {
            Response response = router.handle(TestSupport.frame(
                    TestSupport.envelope(Command.PING, "req-internal", new JsonObject())), "203.0.113.9");
            assertEquals(ResponseCode.INTERNAL_ERROR, response.getCode());
            assertFalse(response.getMessage().contains("secret detail"));
            String combined = String.join("\n", logs);
            assertFalse(combined.contains("secret detail that must not leak"),
                    "RequestRouter logs leaked the exception message: " + combined);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    private void assertEnvelopeError(JsonObject envelope, String expectedRequestId, ResponseCode expectedCode) {
        assertEnvelopeError(TestSupport.frame(envelope), expectedRequestId, expectedCode);
    }

    private void assertEnvelopeError(String json, String expectedRequestId, ResponseCode expectedCode) {
        assertEnvelopeError(json.getBytes(StandardCharsets.UTF_8), expectedRequestId, expectedCode);
    }

    private void assertEnvelopeError(byte[] bytes, String expectedRequestId, ResponseCode expectedCode) {
        EnvelopeException ex = assertThrows(EnvelopeException.class, () -> parser.parse(bytes));
        assertEquals(expectedCode, ex.getCode());
        assertEquals(expectedRequestId, ex.getRequestId());
    }
}
