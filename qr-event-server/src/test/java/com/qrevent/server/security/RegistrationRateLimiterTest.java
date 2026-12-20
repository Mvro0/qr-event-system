package com.qrevent.server.security;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistrationRateLimiterTest {

    @Test
    void blocksAfterMaxAttemptsAndUsesSlidingWindowBoundary() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        RegistrationRateLimiter limiter = new RegistrationRateLimiter(2, 10, false, 100, clock::get);

        assertFalse(limiter.isBlocked("203.0.113.5"));
        limiter.recordAttempt("203.0.113.5");
        assertFalse(limiter.isBlocked("203.0.113.5"));
        limiter.recordAttempt("203.0.113.5");
        assertTrue(limiter.isBlocked("203.0.113.5"));

        // Blocked checks never record an additional hit.
        assertTrue(limiter.isBlocked("203.0.113.5"));
        assertTrue(limiter.isBlocked("203.0.113.5"));

        // Python pops when now - oldest > window, so the exact boundary is
        // still inside the window.
        clock.addAndGet(10_000L);
        assertTrue(limiter.isBlocked("203.0.113.5"));

        clock.addAndGet(1L);
        assertFalse(limiter.isBlocked("203.0.113.5"));
        limiter.recordAttempt("203.0.113.5");
        assertFalse(limiter.isBlocked("203.0.113.5"));
        limiter.recordAttempt("203.0.113.5");
        assertTrue(limiter.isBlocked("203.0.113.5"));
    }

    @Test
    void tracksEachRemoteAddressIndependently() {
        AtomicLong clock = new AtomicLong(0L);
        RegistrationRateLimiter limiter = new RegistrationRateLimiter(1, 60, false, 100, clock::get);

        limiter.recordAttempt("203.0.113.1");
        assertTrue(limiter.isBlocked("203.0.113.1"));
        assertFalse(limiter.isBlocked("203.0.113.2"));

        limiter.recordAttempt("203.0.113.2");
        assertTrue(limiter.isBlocked("203.0.113.2"));
        assertEquals(2, limiter.trackedAddressCount());
    }

    @Test
    void localhostIsExemptByDefaultButCanBeTrackedWhenDisabled() {
        AtomicLong clock = new AtomicLong(0L);
        RegistrationRateLimiter exempt = new RegistrationRateLimiter(1, 60, true, 100, clock::get);
        for (String local : new String[]{"127.0.0.1", "::1", "[::1]", "localhost", " 127.0.0.1 "}) {
            exempt.recordAttempt(local);
            exempt.recordAttempt(local);
            assertFalse(exempt.isBlocked(local), "Expected localhost to be exempt: " + local);
        }
        assertEquals(0, exempt.trackedAddressCount());

        RegistrationRateLimiter strict = new RegistrationRateLimiter(1, 60, false, 100, clock::get);
        strict.recordAttempt("127.0.0.1");
        assertTrue(strict.isBlocked("127.0.0.1"));
        assertEquals(1, strict.trackedAddressCount());
    }

    @Test
    void ignoresNullAndBlankAddresses() {
        RegistrationRateLimiter limiter = new RegistrationRateLimiter(1, 60, false, 100, System::currentTimeMillis);
        limiter.recordAttempt(null);
        limiter.recordAttempt("");
        limiter.recordAttempt("   ");
        assertFalse(limiter.isBlocked(null));
        assertFalse(limiter.isBlocked(""));
        assertEquals(0, limiter.trackedAddressCount());
    }

    @Test
    void boundedTrackingEvictsOldestAddressBucket() {
        AtomicLong clock = new AtomicLong(0L);
        RegistrationRateLimiter limiter = new RegistrationRateLimiter(1, 600, false, 2, clock::get);

        limiter.recordAttempt("198.51.100.1");
        limiter.recordAttempt("198.51.100.2");
        assertTrue(limiter.isBlocked("198.51.100.1"));
        assertTrue(limiter.isBlocked("198.51.100.2"));
        assertEquals(2, limiter.trackedAddressCount());

        limiter.recordAttempt("198.51.100.3");
        assertEquals(2, limiter.trackedAddressCount());
        // Oldest bucket (198.51.100.1) was evicted; the newer two remain.
        assertFalse(limiter.isBlocked("198.51.100.1"));
        assertTrue(limiter.isBlocked("198.51.100.2"));
        assertTrue(limiter.isBlocked("198.51.100.3"));
    }

    @Test
    void rejectsInvalidConfiguration() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RegistrationRateLimiter(0, 60, true, 10));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RegistrationRateLimiter(1, 0, true, 10));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RegistrationRateLimiter(1, 60, true, 0));
    }
}
