package com.qrevent.server.validation;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.service.ServiceException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates and normalizes a public REGISTER payload.
 */
public final class RegistrationValidator {

    public static final int MIN_NAME_LENGTH = 3;
    public static final int MAX_NAME_LENGTH = 100;

    private final int maxCompanions;

    public RegistrationValidator(int maxCompanions) {
        if (maxCompanions < 0) {
            throw new IllegalArgumentException("maxCompanions must not be negative");
        }
        this.maxCompanions = maxCompanions;
    }

    public ValidatedRegistration validate(JsonObject payload) throws ServiceException {
        if (payload == null) {
            throw validation("Invalid registration payload");
        }
        String name = requireTrimmedName(payload, "name", "Name must be between 3 and 100 characters");
        String phone = normalizePhone(payload);
        String email = normalizeEmail(payload, "email", "Invalid email address");

        List<ValidatedRegistration.Companion> companions = validateCompanions(payload);
        validateUniqueEmails(email, companions);
        String paymentProofBase64 = extractPaymentProof(payload);

        return new ValidatedRegistration(name, phone, email, companions, paymentProofBase64);
    }

    private List<ValidatedRegistration.Companion> validateCompanions(JsonObject payload) throws ServiceException {
        if (!payload.has("companions")) {
            return List.of();
        }
        JsonElement companionsElement = payload.get("companions");
        if (companionsElement == null || !companionsElement.isJsonArray()) {
            throw validation("Invalid companions list");
        }
        JsonArray array = companionsElement.getAsJsonArray();
        if (array.size() > maxCompanions) {
            throw validation("Too many companions (maximum " + maxCompanions + ")");
        }
        List<ValidatedRegistration.Companion> companions = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            if (element == null || !element.isJsonObject()) {
                throw validation("Invalid companion information");
            }
            JsonObject companionObject = element.getAsJsonObject();
            String companionName = requireTrimmedName(companionObject, "name",
                    "Companion name must be between 3 and 100 characters");
            String companionEmail = normalizeEmail(companionObject, "email",
                    "Companion email address is invalid");
            companions.add(new ValidatedRegistration.Companion(companionName, companionEmail));
        }
        return companions;
    }

    private void validateUniqueEmails(String leaderEmail,
                                      List<ValidatedRegistration.Companion> companions) throws ServiceException {
        Set<String> seen = new HashSet<>();
        if (!seen.add(leaderEmail)) {
            throw validation("Duplicate email addresses in registration");
        }
        for (ValidatedRegistration.Companion companion : companions) {
            if (!seen.add(companion.email())) {
                throw validation("Duplicate email addresses in registration");
            }
        }
    }

    private String extractPaymentProof(JsonObject payload) throws ServiceException {
        JsonElement proofElement = payload.get("paymentProof");
        if (proofElement == null || !proofElement.isJsonObject()) {
            throw validation("Payment proof is required");
        }
        JsonObject proof = proofElement.getAsJsonObject();
        JsonElement dataElement = proof.get("data");
        if (dataElement == null || !dataElement.isJsonPrimitive()
                || !dataElement.getAsJsonPrimitive().isString()) {
            throw validation("Payment proof data is required");
        }
        String data = dataElement.getAsString();
        if (data.isEmpty()) {
            throw validation("Payment proof data is required");
        }
        // Optional client metadata is intentionally ignored. If present, only
        // its JSON type is checked; values such as filenames are never trusted.
        checkOptionalString(proof, "fileName");
        checkOptionalString(proof, "mimeType");
        return data;
    }

    private static void checkOptionalString(JsonObject object, String field) throws ServiceException {
        if (!object.has(field)) {
            return;
        }
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw validation("Invalid paymentProof " + field);
        }
    }

    private String requireTrimmedName(JsonObject object, String field, String errorMessage)
            throws ServiceException {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw validation("Invalid " + field);
        }
        String raw = element.getAsString();
        String trimmed = TextCompat.strip(raw);
        int length = TextCompat.codePointLength(trimmed);
        if (length < MIN_NAME_LENGTH || length > MAX_NAME_LENGTH) {
            throw validation(errorMessage);
        }
        return trimmed;
    }

    private String normalizePhone(JsonObject payload) throws ServiceException {
        JsonElement element = payload.get("phone");
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw validation("Phone number must be a string");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        String normalized = PhoneNormalizer.normalize(primitive.getAsString());
        if (normalized.isEmpty()) {
            throw validation("Invalid phone number");
        }
        return normalized;
    }

    private String normalizeEmail(JsonObject object, String field, String errorMessage) throws ServiceException {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw validation(errorMessage);
        }
        String normalized = EmailNormalizer.normalize(element.getAsString());
        if (normalized.isEmpty()) {
            throw validation(errorMessage);
        }
        return normalized;
    }

    private static ServiceException validation(String message) {
        return new ServiceException(ResponseCode.VALIDATION_ERROR, message);
    }
}
