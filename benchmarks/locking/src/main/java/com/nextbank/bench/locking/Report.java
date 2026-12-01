package com.nextbank.bench.locking;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Turns the raw runs into tables: the MEDIAN of the repetitions, with the min-max range so that noise is visible. */
final class Report {

    private Report() {}

    static String csvHeader() {
        return "strategy,workload,threads,rep,seconds,committed,insufficient,gave_up,throughput_per_s,p50_ms,p95_ms,p99_ms,max_ms,"
                + "optimistic_conflicts,deadlocks,serialization,lock_timeouts";
    }

    static String csvLine(RunResult r) {
        return String.format(Locale.ROOT, "%s,%s,%d,%d,%.1f,%d,%d,%d,%.1f,%.3f,%.3f,%.3f,%.3f,%d,%d,%d,%d", r.strategy(), r.workload(),
                r.threads(), r.rep(), r.seconds(), r.committed(), r.insufficient(), r.gaveUp(), r.throughput(), r.p50ms(), r.p95ms(), r.p99ms(),
                r.maxMs(), r.conflicts().get(RetryableConflict.Kind.OPTIMISTIC_VERSION), r.conflicts().get(RetryableConflict.Kind.DEADLOCK),
                r.conflicts().get(RetryableConflict.Kind.SERIALIZATION), r.conflicts().get(RetryableConflict.Kind.LOCK_TIMEOUT));
    }

    static String markdown(List<RunResult> runs, List<String> strategyOrder, List<Workload> workloads, List<Integer> threadCounts) {
        StringBuilder sb = new StringBuilder();
        for (Workload w : workloads) {
            sb.append("### ").append(w.name()).append("\n\n").append(w.description()).append("\n\n");
            sb.append("| strategy | threads | transfers/s (median [min–max]) | p50 ms | p95 ms | p99 ms | conflicts per transfer | deadlocks | gave up |\n");
            sb.append("|---|--:|--:|--:|--:|--:|--:|--:|--:|\n");
            for (int threads : threadCounts) {
                for (String s : strategyOrder) {
                    List<RunResult> group = runs.stream()
                            .filter(r -> r.workload().equals(w.name()) && r.threads() == threads && r.strategy().equals(s)).toList();
                    if (group.isEmpty()) {
                        continue;
                    }
                    List<Double> tp = sorted(group.stream().map(RunResult::throughput).toList());
                    sb.append(String.format(Locale.ROOT, "| %s | %d | %.0f [%.0f–%.0f] | %.2f | %.2f | %.2f | %.3f | %d | %d |%n", s, threads,
                            median(tp), tp.get(0), tp.get(tp.size() - 1), median(sorted(group.stream().map(RunResult::p50ms).toList())),
                            median(sorted(group.stream().map(RunResult::p95ms).toList())), median(sorted(group.stream().map(RunResult::p99ms).toList())),
                            median(sorted(group.stream().map(RunResult::conflictRatio).toList())),
                            group.stream().mapToLong(r -> r.conflicts().get(RetryableConflict.Kind.DEADLOCK)).sum(),
                            group.stream().mapToLong(RunResult::gaveUp).sum()));
                }
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static List<Double> sorted(List<Double> values) {
        List<Double> copy = new ArrayList<>(values);
        copy.sort(Comparator.naturalOrder());
        return copy;
    }

    private static double median(List<Double> sorted) {
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    /** Throughput relative to the pessimistic baseline at the same workload and thread count (median of medians). */
    static Map<String, Double> relativeToBaseline(List<RunResult> runs, String workload, int threads, String baseline) {
        Map<String, List<Double>> byStrategy = runs.stream().filter(r -> r.workload().equals(workload) && r.threads() == threads)
                .collect(Collectors.groupingBy(RunResult::strategy, Collectors.mapping(RunResult::throughput, Collectors.toList())));
        double base = byStrategy.containsKey(baseline) ? median(sorted(byStrategy.get(baseline))) : Double.NaN;
        return byStrategy.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> median(sorted(e.getValue())) / base));
    }
}
