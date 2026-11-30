package com.nextbank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    final RetryPolicy policy = new RetryPolicy(Duration.ofSeconds(1), Duration.ofMinutes(5), new Random(1));

    @Test
    void ceilingDoublesEachAttemptThenStaysAtTheCap() {
        assertThat(policy.ceilingAfter(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.ceilingAfter(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.ceilingAfter(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(policy.ceilingAfter(8)).isEqualTo(Duration.ofSeconds(128));
        assertThat(policy.ceilingAfter(9)).isEqualTo(Duration.ofMinutes(4).plusSeconds(16));
        assertThat(policy.ceilingAfter(10)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void neverOverflowsHoweverManyAttempts() {
        for (int attempt : new int[] {31, 63, 64, 1_000, Integer.MAX_VALUE}) {
            assertThat(policy.ceilingAfter(attempt)).isEqualTo(Duration.ofMinutes(5));
        }
        assertThat(policy.ceilingAfter(0)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.ceilingAfter(-5)).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void delayIsJitteredWithinZeroAndTheCeiling() {
        long min = Long.MAX_VALUE, max = 0;
        for (int i = 0; i < 5_000; i++) {
            long ms = policy.delayAfter(4).toMillis();
            assertThat(ms).isBetween(0L, 8_000L);
            min = Math.min(min, ms);
            max = Math.max(max, ms);
        }
        assertThat(max - min).as("full jitter spreads retries across the window").isGreaterThan(6_000);
    }

    @Test
    void rejectsNonsensicalConfiguration() {
        assertThatThrownBy(() -> new RetryPolicy(Duration.ZERO, Duration.ofSeconds(1), new Random()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(Duration.ofSeconds(5), Duration.ofSeconds(1), new Random()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
