package com.nextbank.customer.application.outbox;

import java.time.Duration;
import java.util.random.RandomGenerator;

/** Exponential backoff with full jitter: delay = random(0, min(cap, base * 2^(attempt-1))). */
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

    public Duration ceilingAfter(int attempt) {
        long exponent = Math.min(Math.max(attempt - 1, 0), 30);
        long millis = base.toMillis() * (1L << exponent);
        return millis <= 0 || millis > cap.toMillis() ? cap : Duration.ofMillis(millis);
    }

    public Duration delayAfter(int attempt) {
        long ceiling = ceilingAfter(attempt).toMillis();
        return Duration.ofMillis(ceiling == 0 ? 0 : random.nextLong(ceiling + 1));
    }
}
