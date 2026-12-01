package com.nextbank.notification.application;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * Exponential backoff with FULL jitter: delay = random(0, min(cap, base * 2^(attempt-1))).
 * Jitter prevents every stuck transfer from retrying at the same instant after an outage (thundering herd).
 */
public final class RetryPolicy {

    private final Duration base;
    private final Duration cap;
    private final RandomGenerator random;

    public RetryPolicy(Duration base, Duration cap, RandomGenerator random) {
        if (base.isNegative() || base.isZero() || cap.compareTo(base) < 0) {
            throw new IllegalArgumentException("need 0 < base <= cap");
        }
        this.base = base;
        this.cap = cap;
        this.random = random;
    }

    /** Upper bound of the delay before the retry that follows the given attempt (1-based). */
    public Duration ceilingAfter(int attempt) {
        long exponent = Math.min(Math.max(attempt - 1, 0), 30); // 2^30 keeps the multiplication in range
        long millis = base.toMillis() * (1L << exponent);
        return millis <= 0 || millis > cap.toMillis() ? cap : Duration.ofMillis(millis);
    }

    public Duration delayAfter(int attempt) {
        long ceiling = ceilingAfter(attempt).toMillis();
        return Duration.ofMillis(ceiling == 0 ? 0 : random.nextLong(ceiling + 1));
    }
}
