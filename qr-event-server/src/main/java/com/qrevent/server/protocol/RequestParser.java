package com.qrevent.server.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.qrevent.common.protocol.Command;
import com.qrevent.common.protocol.JsonCodec;
import com.qrevent.common.protocol.ProtocolConstants;
import com.qrevent.common.protocol.ProtocolException;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.common.protocol.Utf8;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Parses and validates protocol envelopes.
 *
 * <p>Envelope rules: strict UTF-8 and strict JSON object at the top level;
 * numeric protocol version {@code 1}; non-blank string request id of at most
 * 128 characters; string command; optional string or null session token; and
 * an optional payload that must be a JSON object when present. Envelope type
 * errors map to {@link ResponseCode#PROTOCOL_ERROR}; unknown command names map
 * to {@link ResponseCode#UNKNOWN_COMMAND}.</p>
 */
public final class RequestParser {

    public static final int MAX_REQUEST_ID_LENGTH = 128;

    private final JsonCodec jsonCodec;

    public RequestParser(JsonCodec jsonCodec) {
        this.jsonCodec = Objects.requireNonNull(jsonCodec, "jsonCodec");
    }

    public ParsedRequest parse(byte[] framePayload) throws EnvelopeException {
        if (framePayload == null) {
            throw protocolError(null, "Missing protocol frame");
        }

        final String json;
        try {
            json = Utf8.decodeStrict(framePayload);
        } catch (ProtocolException e) {
            throw protocolError(null, "Malformed protocol frame: invalid UTF-8");
        }

        final JsonObject object;
        try {
            object = jsonCodec.parseObject(json);
        } catch (ProtocolException e) {
            throw protocolError(null, "Malformed JSON request");
        }

        // A valid requestId is echoed in every response, including errors;
        // an invalid or missing requestId is reported as null.
        String validRequestId = validRequestIdOrNull(object);

        validateVersion(object, validRequestId);
        validateRequestId(object, validRequestId);

        JsonElement commandElement = object.get("command");
        if (commandElement == null || !commandElement.isJsonPrimitive()
                || !commandElement.getAsJsonPrimitive().isString()) {
            throw protocolError(validRequestId, "Invalid or missing command");
        }
        String commandName = commandElement.getAsString();

        String sessionToken = validateSessionToken(object, validRequestId);
        JsonObject payload = validatePayload(object, validRequestId);

        final Command command;
        try {
            command = Command.valueOf(commandName);
        } catch (IllegalArgumentException e) {
            throw new EnvelopeException(validRequestId, ResponseCode.UNKNOWN_COMMAND, "Unknown command");
        }

        return new ParsedRequest(validRequestId, command, sessionToken, payload);
    }

    private static String validRequestIdOrNull(JsonObject object) {
        JsonElement element = object.get("requestId");
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isString()) {
            return null;
        }
        String requestId = primitive.getAsString();
        if (requestId.isBlank() || requestId.length() > MAX_REQUEST_ID_LENGTH) {
            return null;
        }
        return requestId;
    }

    private static void validateVersion(JsonObject object, String requestId) throws EnvelopeException {
        JsonElement versionElement = object.get("version");
        if (versionElement == null || !versionElement.isJsonPrimitive()
                || !versionElement.getAsJsonPrimitive().isNumber()) {
            throw protocolError(requestId, "Invalid or missing protocol version");
        }
        final int version;
        try {
            BigDecimal value = versionElement.getAsBigDecimal();
            version = value.intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw protocolError(requestId, "Invalid protocol version");
        }
        if (version != ProtocolConstants.PROTOCOL_VERSION) {
            throw protocolError(requestId, "Unsupported protocol version");
        }
    }

    private static void validateRequestId(JsonObject object, String validRequestId)
            throws EnvelopeException {
        JsonElement element = object.get("requestId");
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()
                || validRequestId == null) {
            throw protocolError(null, "Invalid or missing requestId");
        }
    }

    private static String validateSessionToken(JsonObject object, String requestId)
            throws EnvelopeException {
        if (!object.has("sessionToken")) {
            return null;
        }
        JsonElement element = object.get("sessionToken");
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw protocolError(requestId, "Invalid sessionToken");
        }
        return element.getAsString();
    }

    private static JsonObject validatePayload(JsonObject object, String requestId)
            throws EnvelopeException {
        if (!object.has("payload")) {
            return new JsonObject();
        }
        JsonElement element = object.get("payload");
        if (element == null || !element.isJsonObject()) {
            throw protocolError(requestId, "Request payload must be a JSON object");
        }
        return element.getAsJsonObject();
    }

    private static EnvelopeException protocolError(String requestId, String message) {
        return new EnvelopeException(requestId, ResponseCode.PROTOCOL_ERROR, message);
    }
}
