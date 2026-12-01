package com.nextbank.bench.locking;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A-08: compares concurrency-control strategies for balance updates (ADR-0005) on the production account schema.
 *
 * <pre>
 *   java -jar target/locking-benchmark.jar --profile quick
 *   java -jar target/locking-benchmark.jar --profile full --out results
 *   options: --strategies a,b  --workloads a,b  --threads 1,8,32  --reps 3  --warmup 3  --measure 10  --migrations path
 *            --fsync on|off   (default on: a commit waits for the WAL to reach the disk, as in production)
 * </pre>
 */
public final class Main {

    private Main() {}

    public static void main(String[] args) throws Exception {
        var opts = new java.util.HashMap<String, String>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            opts.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        }
        boolean full = "full".equals(opts.getOrDefault("profile", "quick"));
        List<Strategy> strategies = list(opts.get("strategies"), Strategies.ALL.stream().map(Strategy::name).toList()).stream().map(Strategies::byName).toList();
        List<Workload> workloads = list(opts.get("workloads"), Workload.ALL.stream().map(Workload::name).toList()).stream().map(Workload::byName).toList();
        List<Integer> threadCounts = list(opts.get("threads"), full ? List.of("1", "8", "32") : List.of("8")).stream().map(Integer::valueOf).toList();
        int reps = Integer.parseInt(opts.getOrDefault("reps", full ? "3" : "1"));
        Duration warmup = Duration.ofSeconds(Long.parseLong(opts.getOrDefault("warmup", full ? "3" : "1")));
        Duration measure = Duration.ofSeconds(Long.parseLong(opts.getOrDefault("measure", full ? "10" : "4")));
        Path migrations = Path.of(opts.getOrDefault("migrations", "../../services/account-service/src/main/resources/db/migration"));
        boolean durable = !"off".equals(opts.getOrDefault("fsync", "on"));
        Path out = Path.of(opts.getOrDefault("out", "results"));
        Files.createDirectories(out);
        String stamp = LocalDate.now().toString() + (full ? "-full" : "-quick") + (durable ? "" : "-fsync-off");

        List<RunResult> results = new ArrayList<>();
        try (Database db = new Database(migrations, durable); PrintWriter csv = new PrintWriter(Files.newBufferedWriter(out.resolve(stamp + ".csv")))) {
            String server = db.describe();
            System.out.println("PostgreSQL: " + server);
            csv.println(Report.csvHeader());
            Runner runner = new Runner(db);
            int total = reps * workloads.size() * threadCounts.size() * strategies.size();
            int done = 0;
            for (int rep = 1; rep <= reps; rep++) {
                // The strategy order is rotated every repetition, so a slow drift (thermals, caches) cannot favour one of them.
                List<Strategy> order = new ArrayList<>(strategies);
                Collections.rotate(order, rep - 1);
                for (Workload w : workloads) {
                    for (int threads : threadCounts) {
                        for (Strategy s : order) {
                            RunResult r = runner.run(s, w, threads, rep, warmup, measure);
                            results.add(r);
                            csv.println(Report.csvLine(r));
                            csv.flush();
                            System.out.printf("[%d/%d] rep %d %-18s %-23s %2d threads: %7.0f tx/s  p99 %7.2f ms  conflicts/tx %.3f  gave up %d%n",
                                    ++done, total, rep, w.name(), s.name(), threads, r.throughput(), r.p99ms(), r.conflictRatio(), r.gaveUp());
                        }
                    }
                }
            }
            String md = Report.markdown(results, strategies.stream().map(Strategy::name).toList(), workloads, threadCounts);
            Files.writeString(out.resolve(stamp + ".md"), "PostgreSQL: " + server + "\n\n" + md);
            System.out.println("\n" + md);
        }
    }

    private static List<String> list(String csv, List<String> defaults) {
        return csv == null ? defaults : Arrays.asList(csv.split(","));
    }
}
