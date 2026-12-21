package com.qrevent.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.qrevent.ServiceException;

/**
 * Small typed readers for JSON payload fields, with safe validation errors.
 */
public final class Payload {

    private Payload() {
    }

    public static String string(JsonObject payload, String field, int maxLength)
            throws ServiceException {
        JsonElement element = payload == null ? null : payload.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw invalid(field + " is required");
        }
        String value = element.getAsString();
        if (value.isEmpty() || value.length() > maxLength) {
            throw invalid(field + " is invalid");
        }
        return value;
    }

    public static String optionalString(JsonObject payload, String field, String fallback,
                                        int maxLength) throws ServiceException {
        JsonElement element = payload == null ? null : payload.get(field);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw invalid(field + " must be a string");
        }
        String value = element.getAsString().trim();
        if (value.length() > maxLength) {
            throw invalid(field + " is too long");
        }
        return value.isEmpty() ? fallback : value;
    }

    public static long positiveLong(JsonObject payload, String field) throws ServiceException {
        JsonElement element = payload == null ? null : payload.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw invalid(field + " is required");
        }
        long value;
        try {
            value = element.getAsLong();
        } catch (NumberFormatException e) {
            throw invalid(field + " is invalid");
        }
        if (value < 1) {
            throw invalid(field + " is invalid");
        }
        return value;
    }

    public static boolean bool(JsonObject payload, String field) throws ServiceException {
        JsonElement element = payload == null ? null : payload.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw invalid(field + " must be true or false");
        }
        return element.getAsBoolean();
    }

    public static ServiceException invalid(String message) {
        return new ServiceException(ResponseCode.VALIDATION_ERROR, message);
    }
}
