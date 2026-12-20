package com.qrevent.server.security;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/**
 * Generates attendee tokens equivalent to Python
 * {@code secrets.token_urlsafe(16)}: 16 cryptographically random bytes encoded
 * with URL-safe Base64 without padding.
 */
public final class AttendeeTokenGenerator {

    private static final int TOKEN_BYTES = 16;

    private final SecureRandom secureRandom;

    public AttendeeTokenGenerator() {
        this(new SecureRandom());
    }

    public AttendeeTokenGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    public String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
