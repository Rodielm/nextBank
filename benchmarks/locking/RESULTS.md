# A-08 — Locking strategies for transfers: measured results

Status: **implemented and measured** (run of 2026-12-01). Raw data: `results/2026-12-01-full.csv`
(one row per run), `results/2026-12-01-full.md` (generated tables), `results/run.log`,
`results/environment.txt`.

## Question

How do four ways of moving money between two accounts behave as contention grows?

| strategy | what it does |
|---|---|
| `pessimistic-ordered` | `SELECT … FOR UPDATE` on both rows in ascending id order, then update. **This is what account-service does today.** |
| `optimistic-version` | read both rows, update with `WHERE version = ?`; on zero rows updated, roll back and retry. |
| `atomic-update-ordered` | `UPDATE … SET balance = balance ± ? WHERE balance >= ?` in ascending id order, no prior read. |
| `atomic-update-unordered` | same statements, but in debit-then-credit order (no global lock order). A deliberate negative control. |

All four write exactly the same rows (ledger transaction, two entries, balance updates) against the
**production schema** (Flyway V1, V2, V4 of account-service: immutability triggers, deferred
balanced-transaction constraint, CHECKs).

## Hardware and method

- Laptop: Intel Core i7-1185G7 (4 cores / 8 threads), 15 GiB RAM, Linux 7.2.15, Docker 29.9.2, Java 21.0.10.
- CPU governor `powersave`, power profile `balanced`, load average ~3.8 before the run
  (other processes were running; an unrelated MariaDB container was idle).
- PostgreSQL 17.6 in Testcontainers, defaults except **`fsync=on`** (Testcontainers' image starts with
  `fsync=off`, which would hide commit cost). `synchronous_commit=on`, `shared_buffers=128MB`,
  `deadlock_timeout=1s` (default), isolation `read committed`.
- The load generator and the database run **on the same machine and compete for the same CPU**.
- Closed loop: N worker threads, each issues its next transfer as soon as the previous one ends.
  Threads: 1, 8, 32. Each run: 3 s warm-up + 10 s measured. **3 repetitions** per cell, strategy
  order rotated, a fresh database cloned from a template for every run.
- Tables report the **median** and the **min–max** over the 3 repetitions. Latency is per committed
  transfer including retries. Total: 144 runs, about 35 minutes.
- Invariants asserted after every run (Σ ledger = 0, no negative balance, balance = Σ entries,
  money conserved): **0 violations in 144 runs**. `gave up` (retry budget exhausted) was 0 everywhere.

Workloads: `low-contention` (10 000 accounts), `medium-contention` (100), `high-contention` (10),
`hot-account` (1 000 accounts, 80 % of transfers touch one shared account).

## Results (transfers/s, median [min–max])

| workload | threads | pessimistic-ordered | optimistic-version | atomic-ordered | atomic-unordered |
|---|--:|--:|--:|--:|--:|
| low | 8 | 1914 [915–2536] | 1746 [727–2215] | 1501 [745–2503] | 2598 [2142–3086] |
| low | 32 | 3705 [3039–3780] | 3881 [3509–4015] | 4175 [3864–4340] | 3560 [3001–4111] |
| medium | 8 | 1772 [1251–2271] | 1500 [1473–1973] | 2012 [1560–2883] | 1925 [1723–1936] |
| medium | 32 | **3687** [2681–3700] | 2263 [1164–2658] | 2831 [2451–2972] | **405** [185–516] |
| high | 8 | 1006 [892–1100] | 906 [895–1168] | 988 [860–1097] | **25** [13–30] |
| high | 32 | 1051 [1044–1108] | 866 [772–878] | 1239 [1215–1295] | **1** [1–2] |
| hot | 8 | 630 [518–787] | 590 [582–637] | 631 [614–822] | 368 [341–378] |
| hot | 32 | 743 [719–743] | 374 [369–375] | 806 [777–806] | **88** [75–99] |

Selected tail latency and failure counters (32 threads):

| workload | strategy | p99 ms | conflicts / transfer | deadlocks |
|---|---|--:|--:|--:|
| high | pessimistic-ordered | 407 | 0 | 0 |
| high | optimistic-version | 570 | 4.66 | 0 |
| high | atomic-ordered | 321 | 0 | 0 |
| high | atomic-unordered | 12 114 | 3.17 | 72 |
| hot | optimistic-version | 575 | 11.54 | 0 |
| hot | atomic-unordered | 4 180 | 0.01 | 33 |

Full tables, including 1 thread, p50/p95 and every workload, are in `results/2026-12-01-full.md`.

## What the data supports

1. **Lock ordering is the decisive factor.** Without a global order, deadlocks appear as soon as
   several workers touch overlapping accounts (9 at 8 threads/100 accounts, 43–72 in the 10-account
   workload). PostgreSQL only resolves a deadlock after `deadlock_timeout` (1 s), so throughput
   collapses to 1–25 transfers/s and p99 reaches seconds. The two ordered strategies recorded **0 deadlocks in
   every run**.
2. **Optimistic versioning pays for contention with retries.** It was competitive when transfers rarely
   meet, but needed 0.9 retries per transfer at 100 accounts/32 threads, 4.7 at 10 accounts and 11.5 in the hot-account
   workload, where it reached about half the throughput of the ordered strategies and the worst
   p95 of the correct strategies. For write-heavy, always-conflicting money movement it adds wasted work without removing waiting.
3. **`pessimistic-ordered` and `atomic-update-ordered` are close.** With low contention the differences
   are inside the run-to-run noise (ranges overlap). Under high and hot contention at 32 threads
   `atomic-update-ordered` was 15–20 % higher and its ranges did not overlap `pessimistic-ordered`'s,
   but with only 3 repetitions that is a hint, not a proven difference; at 8 threads the ranges overlap.
4. **Decision for nextBank: keep `pessimistic-ordered`** (ADR-0005). It was never the worst correct
   option, it has no retry logic, and the possible gain from `atomic-update-ordered` is small and
   unconfirmed. Moving to atomic updates would also change how insufficient funds and the ledger-balance
   cross-check are reported; that is a separate decision that needs a longer, quieter run first.

## Limits — read before quoting any number

- **Noise is large.** One-thread rows vary by up to 1.7× between repetitions (for example 376–637) on this
  laptop with a `powersave` governor and background load. Only differences that exceed the min–max
  ranges, and that agree with the mechanism (deadlocks, retries), are claimed above.
- 3 repetitions of 10 s are enough to see order-of-magnitude effects (deadlock collapse) but not
  differences of 10–20 %.
- Client and database share one machine and CPU; there is **no network latency**. Real deployments add a round trip per statement,
  which lengthens lock holding and would favour strategies with fewer round trips (the atomic updates).
  This was not measured.
- Closed-loop load measures peak capacity, not latency at a fixed arrival rate, and is subject to coordinated omission.
- Single PostgreSQL node, no replicas, default memory settings, accounts pre-created and balances large enough
  that "insufficient funds" is negligible. Absolute numbers are not predictions for AWS.
- Only this schema and this transfer shape: two accounts, one ledger transaction, two entries.

## Reproduce

```bash
make bench-locking                      # full profile, about 35 minutes; needs Docker
# or, from benchmarks/locking:
../../services/account-service/mvnw -q package   # or ./mvnw -q package
java -jar target/locking-benchmark.jar --profile quick   # ~2 minutes smoke run
java -jar target/locking-benchmark.jar --profile full --out results
```

Close other workloads and set the CPU governor to `performance` for steadier numbers.
