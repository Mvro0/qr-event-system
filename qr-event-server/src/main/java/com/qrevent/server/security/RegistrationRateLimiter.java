package com.qrevent.server.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Per-IP sliding-window rate limiter for public registration attempts.
 *
 * <p>Matches the legacy behavior: an attempt list is checked before work
 * begins and an attempt is recorded only after the registration fields pass
 * validation. Loopback clients can be exempted (enabled by default) and the
 * number of tracked IP addresses is bounded to keep memory usage bounded under
 * address-spoofed or widely distributed traffic.</p>
 */
public final class RegistrationRateLimiter {

    private final int maxAttempts;
    private final long windowMillis;
    private final boolean exemptLocalhost;
    private final int maxTrackedIps;
    private final LongSupplier clockMillis;

    private final LinkedHashMap<String, Deque<Long>> attempts = new LinkedHashMap<>();

    public RegistrationRateLimiter(int maxAttempts,
                                   int windowSeconds,
                                   boolean exemptLocalhost,
                                   int maxTrackedIps) {
        this(maxAttempts, windowSeconds, exemptLocalhost, maxTrackedIps, System::currentTimeMillis);
    }

    RegistrationRateLimiter(int maxAttempts,
                            int windowSeconds,
                            boolean exemptLocalhost,
                            int maxTrackedIps,
                            LongSupplier clockMillis) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (windowSeconds < 1) {
            throw new IllegalArgumentException("windowSeconds must be at least 1");
        }
        if (maxTrackedIps < 1) {
            throw new IllegalArgumentException("maxTrackedIps must be at least 1");
        }
        this.maxAttempts = maxAttempts;
        this.windowMillis = windowSeconds * 1000L;
        this.exemptLocalhost = exemptLocalhost;
        this.maxTrackedIps = maxTrackedIps;
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
    }

    /**
     * Returns true when the IP has already used its full allowance inside the
     * sliding window. Exempt and missing addresses are never blocked.
     */
    public synchronized boolean isBlocked(String remoteAddress) {
        String key = keyFor(remoteAddress);
        if (key == null) {
            return false;
        }
        Deque<Long> hits = attempts.get(key);
        if (hits == null) {
            return false;
        }
        prune(hits, clockMillis.getAsLong());
        if (hits.isEmpty()) {
            attempts.remove(key);
            return false;
        }
        return hits.size() >= maxAttempts;
    }

    /**
     * Records one attempt for a non-exempt IP.
     */
    public synchronized void recordAttempt(String remoteAddress) {
        String key = keyFor(remoteAddress);
        if (key == null) {
            return;
        }
        long now = clockMillis.getAsLong();
        Deque<Long> hits = attempts.get(key);
        if (hits == null) {
            while (attempts.size() >= maxTrackedIps) {
                Iterator<Map.Entry<String, Deque<Long>>> iterator = attempts.entrySet().iterator();
                if (!iterator.hasNext()) {
                    break;
                }
                iterator.next();
                iterator.remove();
            }
            hits = new ArrayDeque<>();
            attempts.put(key, hits);
        } else {
            prune(hits, now);
        }
        hits.addLast(now);
    }

    /**
     * Returns the number of tracked IP buckets (for tests and diagnostics).
     */
    public synchronized int trackedAddressCount() {
        return attempts.size();
    }

    private void prune(Deque<Long> hits, long now) {
        while (!hits.isEmpty() && now - hits.peekFirst() > windowMillis) {
            hits.removeFirst();
        }
    }

    private String keyFor(String remoteAddress) {
        if (remoteAddress == null) {
            return null;
        }
        String trimmed = remoteAddress.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (exemptLocalhost && isLoopbackAddress(trimmed)) {
            return null;
        }
        return trimmed;
    }

    static boolean isLoopbackAddress(String address) {
        String candidate = address;
        if (candidate.startsWith("[") && candidate.endsWith("]") && candidate.length() > 2) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        int zoneIndex = candidate.indexOf('%');
        if (zoneIndex > 0) {
            candidate = candidate.substring(0, zoneIndex);
        }
        if (candidate.equalsIgnoreCase("localhost")) {
            return true;
        }
        // Only attempt numeric literal parsing; never trigger a DNS lookup for
        // a client-provided hostname.
        if (!candidate.matches("[0-9a-fA-F:.]+")) {
            return false;
        }
        try {
            return InetAddress.getByName(candidate).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
