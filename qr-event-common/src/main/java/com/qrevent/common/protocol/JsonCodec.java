package com.qrevent.common.protocol;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonIOException;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.util.Objects;

/**
 * Gson-based JSON serialization for protocol envelopes.
 *
 * <p>Decoding uses strict JSON syntax. Instances are immutable after
 * construction and safe for concurrent use; Gson is thread-safe.</p>
 */
public final class JsonCodec {

    private final Gson gson;

    public JsonCodec() {
        this.gson = new GsonBuilder()
                .serializeNulls()
                .disableHtmlEscaping()
                .setStrictness(Strictness.STRICT)
                .create();
    }

    public String toJson(Object value) {
        Objects.requireNonNull(value, "value");
        try {
            return gson.toJson(value);
        } catch (JsonIOException e) {
            throw new ProtocolException("Unable to serialize JSON", e);
        }
    }

    /**
     * Parses a strict JSON document whose top-level value must be an object.
     * Comments, unquoted names, single-quoted strings, trailing commas, and
     * trailing content are rejected.
     */
    public JsonObject parseObject(String json) {
        if (json == null || json.isBlank()) {
            throw new ProtocolException("JSON payload is empty");
        }
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement element = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new ProtocolException("Malformed JSON: trailing content after JSON value");
            }
            if (element == null || !element.isJsonObject()) {
                throw new ProtocolException("JSON payload must be an object");
            }
            return element.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new ProtocolException("Malformed JSON: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new ProtocolException("Malformed JSON: " + e.getMessage(), e);
        }
    }

    public <T> T fromJson(String json, Class<T> type) {
        Objects.requireNonNull(type, "type");
        if (json == null || json.isBlank()) {
            throw new ProtocolException("JSON payload is empty");
        }
        final T value;
        try {
            value = gson.fromJson(json, type);
        } catch (JsonSyntaxException e) {
            throw new ProtocolException("Malformed JSON: " + e.getMessage(), e);
        } catch (JsonParseException e) {
            throw new ProtocolException("Malformed JSON: " + e.getMessage(), e);
        }
        if (value == null) {
            throw new ProtocolException("JSON payload decoded to null");
        }
        return value;
    }
}
