package com.qrevent.server.validation;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.qrevent.common.protocol.ResponseCode;
import com.qrevent.server.service.ServiceException;
import com.qrevent.server.support.TestSupport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistrationValidatorTest {

    private final RegistrationValidator validator = new RegistrationValidator(2);

    @Test
    void validatesAndNormalizesRegistration() throws Exception {
        JsonObject payload = TestSupport.registrationPayload(
                "  Ahmed Ali  ",
                "+20 101-234-5678",
                " John Doe <Ahmed@Example.COM> ",
                TestSupport.companion(" Mona Hassan ", "Mona@Example.com"));
        payload.getAsJsonObject("paymentProof").addProperty("fileName", "../../evil.jpg");

        ValidatedRegistration result = validator.validate(payload);

        assertEquals("Ahmed Ali", result.name());
        assertEquals("01012345678", result.phone());
        assertEquals("ahmed@example.com", result.email());
        assertEquals(1, result.companions().size());
        assertEquals("Mona Hassan", result.companions().get(0).name());
        assertEquals("mona@example.com", result.companions().get(0).email());
        assertEquals(2, result.allPeople().size());
        assertTrue(result.allPeople().get(0).leader());
        assertEquals("ahmed@example.com", result.allPeople().get(0).email());
        assertEquals(TestSupport.base64(TestSupport.jpegBytes()), result.paymentProofBase64());
    }

    @Test
    void companionsAreOptionalAndEmptyArrayIsValid() throws Exception {
        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com");
        payload.remove("companions");
        assertEquals(0, validator.validate(payload).companions().size());

        JsonObject withEmpty = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "ahmed@example.com");
        withEmpty.add("companions", new JsonArray());
        assertEquals(0, validator.validate(withEmpty).companions().size());
    }

    @Test
    void nameLengthUsesUnicodeCodePoints() throws Exception {
        JsonObject emojiName = TestSupport.registrationPayload("\uD83D\uDE00\uD83D\uDE00a",
                "01012345678", "emoji@example.com");
        assertEquals("\uD83D\uDE00\uD83D\uDE00a", validator.validate(emojiName).name());

        assertValidationError(payloadWithName("\uD83D\uDE00\uD83D\uDE00"), "Name must be between");
        assertValidationError(payloadWithName("ab"), "Name must be between");
        assertValidationError(payloadWithName("   ab   "), "Name must be between");
        assertValidationError(payloadWithName("a".repeat(101)), "Name must be between");
        assertEquals("a".repeat(100), validator.validate(payloadWithName("a".repeat(100))).name());
        assertEquals("abc", validator.validate(payloadWithName("\u0085abc\u00A0")).name());
    }

    @Test
    void rejectsMissingOrInvalidCoreFields() {
        assertValidationError(missingField("name"), "Invalid name");
        assertValidationError(missingField("phone"), "Phone number");
        assertValidationError(missingField("email"), "Invalid email");

        JsonObject numericName = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        numericName.addProperty("name", 123);
        assertValidationError(numericName, "Invalid name");

        JsonObject numericPhone = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        numericPhone.addProperty("phone", 1012345678);
        assertValidationError(numericPhone, "Phone number must be a string");

        JsonObject badPhone = TestSupport.registrationPayload("Ahmed Ali", "12345", "a@example.com");
        assertValidationError(badPhone, "Invalid phone number");

        JsonObject badEmail = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "not-an-email");
        assertValidationError(badEmail, "Invalid email address");
    }

    @Test
    void rejectsInvalidCompanionStructuresAndLimits() {
        JsonObject tooMany = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com",
                TestSupport.companion("One Person", "one@example.com"),
                TestSupport.companion("Two Person", "two@example.com"),
                TestSupport.companion("Three Person", "three@example.com"));
        assertValidationError(tooMany, "Too many companions");

        JsonObject notArray = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        notArray.addProperty("companions", "none");
        assertValidationError(notArray, "Invalid companions list");

        JsonObject nullCompanions = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        nullCompanions.add("companions", JsonNull.INSTANCE);
        assertValidationError(nullCompanions, "Invalid companions list");

        JsonObject nonObjectCompanion = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        JsonArray array = new JsonArray();
        array.add("string-companion");
        nonObjectCompanion.add("companions", array);
        assertValidationError(nonObjectCompanion, "Invalid companion information");

        JsonObject badCompanionName = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com",
                TestSupport.companion("ab", "ok@example.com"));
        assertValidationError(badCompanionName, "Companion name");

        JsonObject badCompanionEmail = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com",
                TestSupport.companion("Valid Name", "bad-email"));
        assertValidationError(badCompanionEmail, "Companion email");
    }

    @Test
    void rejectsDuplicateEmailsWithinRequestAfterNormalization() {
        JsonObject leaderDuplicate = TestSupport.registrationPayload("Ahmed Ali", "01012345678",
                "Ahmed@Example.com", TestSupport.companion("Other Person", "ahmed@example.com"));
        assertValidationError(leaderDuplicate, "Duplicate email");

        JsonObject companionDuplicate = TestSupport.registrationPayload("Ahmed Ali", "01012345678",
                "leader@example.com",
                TestSupport.companion("First Person", "same@example.com"),
                TestSupport.companion("Second Person", "SAME@example.com"));
        assertValidationError(companionDuplicate, "Duplicate email");
    }

    @Test
    void rejectsMissingOrInvalidPaymentProof() {
        assertValidationError(payloadWithout("paymentProof"), "Payment proof");
        JsonObject nonObjectProof = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        nonObjectProof.addProperty("paymentProof", "abc");
        assertValidationError(nonObjectProof, "Payment proof");

        JsonObject missingData = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        missingData.add("paymentProof", new JsonObject());
        assertValidationError(missingData, "Payment proof data");

        JsonObject emptyData = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        JsonObject proof = new JsonObject();
        proof.addProperty("data", "");
        emptyData.add("paymentProof", proof);
        assertValidationError(emptyData, "Payment proof data");

        JsonObject wrongData = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        JsonObject wrongProof = new JsonObject();
        wrongProof.addProperty("data", 123);
        wrongData.add("paymentProof", wrongProof);
        assertValidationError(wrongData, "Payment proof data");

        JsonObject badMetadata = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        badMetadata.getAsJsonObject("paymentProof").addProperty("fileName", 5);
        assertValidationError(badMetadata, "Invalid paymentProof fileName");

        JsonObject nullMetadata = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        nullMetadata.getAsJsonObject("paymentProof").add("mimeType", JsonNull.INSTANCE);
        try {
            assertEquals("Ahmed Ali", validator.validate(nullMetadata).name());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static JsonObject payloadWithName(String name) {
        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        payload.addProperty("name", name);
        return payload;
    }

    private static JsonObject missingField(String field) {
        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        payload.remove(field);
        return payload;
    }

    private static JsonObject payloadWithout(String field) {
        JsonObject payload = TestSupport.registrationPayload("Ahmed Ali", "01012345678", "a@example.com");
        payload.remove(field);
        return payload;
    }

    private void assertValidationError(JsonObject payload, String messagePart) {
        ServiceException ex = assertThrows(ServiceException.class, () -> validator.validate(payload));
        assertEquals(ResponseCode.VALIDATION_ERROR, ex.getCode());
        assertTrue(ex.getMessage().contains(messagePart),
                "Expected message containing '" + messagePart + "' but was: " + ex.getMessage());
    }
}
