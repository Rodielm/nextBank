package com.nextbank.bench.locking;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Which accounts a transfer touches. {@code hotShare} is the fraction of transfers that have the first ("hot")
 * account as one of their two ends (in a random direction), like a fee or settlement account that everybody pays.
 */
record Workload(String name, int accounts, double hotShare, String description) {

    static final BigDecimal INITIAL_BALANCE = new BigDecimal("10000.00");

    static final List<Workload> ALL = List.of(
            new Workload("low-contention", 10_000, 0, "10 000 accounts, uniformly random pairs: transfers almost never meet"),
            new Workload("medium-contention", 100, 0, "100 accounts, uniformly random pairs"),
            new Workload("high-contention", 10, 0, "10 accounts, uniformly random pairs: every transfer meets others"),
            new Workload("hot-account", 1_000, 0.8, "1 000 accounts, 80% of transfers have one shared hot account as an end"));

    static Workload byName(String name) {
        return ALL.stream().filter(w -> w.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown workload " + name));
    }

    /** A random transfer between two DIFFERENT accounts, 1.00 to 50.00 EUR. */
    Transfer next(List<UUID> ids) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int a;
        int b;
        if (hotShare > 0 && r.nextDouble() < hotShare) {
            int other = 1 + r.nextInt(ids.size() - 1);
            boolean hotIsSource = r.nextBoolean();
            a = hotIsSource ? 0 : other;
            b = hotIsSource ? other : 0;
        } else {
            a = r.nextInt(ids.size());
            do {
                b = r.nextInt(ids.size());
            } while (b == a);
        }
        BigDecimal amount = BigDecimal.valueOf(100 + r.nextInt(4901), 2);
        return new Transfer(UUID.randomUUID(), ids.get(a), ids.get(b), amount);
    }
}
