package com.nextbank.bench.locking;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * A CLOSED-loop load: {@code threads} workers, each with its own connection, issue the next transfer the moment the
 * previous one finishes. That measures the saturation throughput of the strategy; the latencies are those of a
 * saturated system and are NOT what an open arrival process (real users) would see.
 */
final class Runner {

    private static final int MAX_RETRIES = 500;

    private final Database db;

    Runner(Database db) {
        this.db = db;
    }

    RunResult run(Strategy strategy, Workload workload, int threads, int rep, Duration warmup, Duration measure) throws Exception {
        List<UUID> ids = db.template(workload.accounts());
        String dbName = db.newRun(workload.accounts());
        AtomicLong totalCommitted = new AtomicLong();
        try {
            long start = System.nanoTime() + Duration.ofSeconds(1).toNanos();
            long measureStart = start + warmup.toNanos();
            long end = measureStart + measure.toNanos();
            List<Worker> workers = new ArrayList<>();
            List<Thread> pool = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Worker w = new Worker(db, strategy, workload, ids, dbName, start, measureStart, end, totalCommitted);
                workers.add(w);
                Thread t = new Thread(w, "bench-" + i);
                pool.add(t);
                t.start();
            }
            for (Thread t : pool) {
                t.join();
            }
            for (Worker w : workers) {
                if (w.failure != null) {
                    throw new IllegalStateException("worker failed", w.failure);
                }
            }
            try (Connection c = db.connect(dbName)) {
                Database.assertInvariants(c, workload.accounts(), totalCommitted.get());
            }
            return summarise(strategy, workload, threads, rep, measure, workers);
        } finally {
            db.drop(dbName);
        }
    }

    private static RunResult summarise(Strategy s, Workload w, int threads, int rep, Duration measure, List<Worker> workers) {
        long committed = 0, insufficient = 0, gaveUp = 0;
        EnumMap<RetryableConflict.Kind, Long> conflicts = new EnumMap<>(RetryableConflict.Kind.class);
        for (RetryableConflict.Kind k : RetryableConflict.Kind.values()) {
            conflicts.put(k, 0L);
        }
        int n = workers.stream().mapToInt(x -> x.latencyCount).sum();
        long[] all = new long[n];
        int pos = 0;
        for (Worker x : workers) {
            committed += x.committed;
            insufficient += x.insufficient;
            gaveUp += x.gaveUp;
            x.conflicts.forEach((k, v) -> conflicts.merge(k, v, Long::sum));
            System.arraycopy(x.latencies, 0, all, pos, x.latencyCount);
            pos += x.latencyCount;
        }
        Arrays.sort(all);
        return new RunResult(s.name(), w.name(), threads, rep, measure.toNanos() / 1e9, committed, insufficient, gaveUp, conflicts,
                pct(all, 0.50), pct(all, 0.95), pct(all, 0.99), n == 0 ? 0 : all[n - 1] / 1e6);
    }

    private static double pct(long[] sorted, double p) {
        return sorted.length == 0 ? 0 : sorted[Math.min(sorted.length - 1, (int) Math.ceil(p * sorted.length) - 1)] / 1e6;
    }

    private static final class Worker implements Runnable {
        final Strategy strategy;
        final Workload workload;
        final List<UUID> ids;
        final String dbName;
        final long start, measureStart, end;
        final AtomicLong totalCommitted;
        final Database db;

        long committed, insufficient, gaveUp;
        final EnumMap<RetryableConflict.Kind, Long> conflicts = new EnumMap<>(RetryableConflict.Kind.class);
        long[] latencies = new long[1 << 16];
        int latencyCount;
        Throwable failure;

        Worker(Database db, Strategy strategy, Workload workload, List<UUID> ids, String dbName, long start, long measureStart,
                long end, AtomicLong totalCommitted) {
            this.db = db;
            this.strategy = strategy;
            this.workload = workload;
            this.ids = ids;
            this.dbName = dbName;
            this.start = start;
            this.measureStart = measureStart;
            this.end = end;
            this.totalCommitted = totalCommitted;
        }

        @Override
        public void run() {
            try (Connection c = db.connect(dbName)) {
                c.setAutoCommit(false);
                try (var st = c.createStatement()) {
                    st.execute("set lock_timeout = '5s'"); // the same bound the Account Service uses
                }
                c.commit();
                while (System.nanoTime() < start) {
                    Thread.onSpinWait();
                }
                while (System.nanoTime() < end) {
                    one(c);
                }
            } catch (Throwable t) {
                failure = t;
            }
        }

        private void one(Connection c) throws SQLException {
            Transfer t = workload.next(ids);
            long begin = System.nanoTime();
            for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
                try {
                    Outcome o = strategy.attempt(c, t);
                    long done = System.nanoTime();
                    boolean measured = done >= measureStart && done < end;
                    if (o == Outcome.COMMITTED) {
                        totalCommitted.incrementAndGet();
                    }
                    if (measured) {
                        if (o == Outcome.COMMITTED) {
                            committed++;
                            if (latencyCount == latencies.length) {
                                latencies = Arrays.copyOf(latencies, latencies.length * 2);
                            }
                            latencies[latencyCount++] = done - begin;
                        } else {
                            insufficient++;
                        }
                    }
                    return;
                } catch (RetryableConflict conflict) {
                    long now = System.nanoTime();
                    if (now >= measureStart && now < end) {
                        conflicts.merge(conflict.kind(), 1L, Long::sum);
                    }
                    // short randomised exponential backoff (up to ~1.6 ms), so losers do not collide again at once
                    LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(50_000L << Math.min(attempt, 5)) + 1);
                }
            }
            if (System.nanoTime() >= measureStart) {
                gaveUp++;
            }
        }
    }
}
