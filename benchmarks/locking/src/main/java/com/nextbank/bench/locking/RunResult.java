package com.nextbank.bench.locking;

import java.util.Map;

/** What one run (one strategy, one workload, one thread count, one repetition) measured, in its measurement window. */
record RunResult(String strategy, String workload, int threads, int rep, double seconds, long committed, long insufficient,
        long gaveUp, Map<RetryableConflict.Kind, Long> conflicts, double p50ms, double p95ms, double p99ms, double maxMs) {

    double throughput() {
        return committed / seconds;
    }

    long conflictsTotal() {
        return conflicts.values().stream().mapToLong(Long::longValue).sum();
    }

    /** Conflicts per finished transfer: how much work was thrown away and redone. */
    double conflictRatio() {
        long finished = committed + insufficient;
        return finished == 0 ? 0 : (double) conflictsTotal() / finished;
    }
}
