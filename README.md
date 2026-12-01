# nextBank

An educational, production-inspired **distributed banking platform** (simulated money, fictional customers).
It is a laboratory for Java 21 concurrency, event-driven design, financial correctness and AWS integration —
not a CRUD demo, and not a real bank.

> **Status: backend MVP in progress.** What is built is listed under *Implemented*; everything else is *Planned*.
> No claim below is made for planned items.

## Architecture

```mermaid
flowchart LR
    client([Client])
    subgraph services
        T[Transfer Service :8081]
        A[Account Service :8080<br/>authoritative ledger]
        N[Notification Service :8082]
    end
    subgraph aws["AWS (emulated locally by Floci)"]
        SNS1[[SNS account-events]]
        SNS2[[SNS transfer-events]]
        Q[[SQS notification-events]]
        DLQ[[DLQ]]
    end
    client -->|POST /transfers 202| T
    client -->|accounts, fundings| A
    T -->|"idempotent ledger command<br/>(timeout + circuit breaker)"| A
    A -->|outbox relay| SNS1
    T -->|outbox relay| SNS2
    SNS1 --> Q
    SNS2 --> Q
    Q -->|redrive after 5 failures| DLQ
    Q --> N
    N -->|SMTP| M([Mailpit])
```

Each service owns its PostgreSQL database (`account_db`, `transfer_db`, `notification_db`) and is built, tested and
deployed independently. Services never read each other's tables; they talk through REST and events.

## Implemented

**Account Service** — the single source of truth for money.
- Double-entry, **append-only ledger**: every journal transaction must sum to zero; updates and deletes are
  refused by the database itself (triggers), as are unbalanced journals (deferred constraint) and negative customer
  balances.
- `Money` value object (`BigDecimal` + currency, never rounds implicitly, no `double` anywhere in the domain).
- Account lifecycle, simulated funding, and **atomic transfers in one local ACID transaction** (accounts locked in a
  fixed order, so opposing transfers cannot deadlock). Idempotent by reference.
- REST API with RFC 9457 problem documents, keyset pagination, OpenAPI.
- Publishes `AccountOpened` through a **transactional outbox**.

**Transfer Service** — the transfer lifecycle.
- `POST /api/v1/transfers` with `Idempotency-Key` returns **202** and a status resource; the work is queued durably.
- A worker drives each transfer to `COMPLETED` / `FAILED` by calling the ledger. The call has timeouts and a
  circuit breaker. An *uncertain* outcome (timeout, 5xx) is **retried, never failed**: the ledger command is
  idempotent, so a retry cannot move money twice, even after a crash between the ledger commit and the bookkeeping.
- Publishes `TransferCompleted` / `TransferFailed`; the outcome and its event are written atomically.

**Notification Service** — event consumer.
- Consumes the events from SQS, **idempotent** (inbox keyed by `eventId`), tolerant of out-of-order delivery
  (retry with exponential backoff and jitter, then dead-letter queue).
- Queues emails durably and sends them over SMTP (Mailpit locally); delivery state is tracked per notification.
- Recipient addresses are **synthetic** until a Customer Service exists.

**Cross-cutting**
- Event contracts in [`contracts/events`](contracts/events), checked by producers and consumer.
- Correlation id propagated across HTTP, the asynchronous worker and every log line.
- ArchUnit rules enforce the hexagonal boundaries; the application layers of transfer and notification are free of
  framework code.

## Planned (not built yet)
Customer Service, authentication and authorisation (Keycloak/OAuth2), fund reservations and a risk/settlement saga,
statements (PDF/S3), scheduled transfers, Angular dashboard, Kafka comparison, virtual-thread/CompletableFuture
benchmarks, OpenTelemetry/Prometheus/Grafana, Terraform and any real AWS deployment.

## Delivery guarantees (what is and is not promised)
- Messaging is **at-least-once and unordered**. Nothing here claims exactly-once.
- Consumers are *effectively-once per consumer database* (idempotent inbox). An email can in rare crash windows be
  sent twice; it carries a stable `Message-ID`.
- There is **no authentication yet**: the `/internal` endpoints and ownership checks are open. Local use only.

## Run it locally

Prerequisites: Docker with Compose, Java 21, `make`, `openssl`, and for the demo `curl`, `jq`, `psql`, `aws`, `uuidgen`.

```bash
make up       # PostgreSQL (one DB + role per service), Mailpit, Floci; creates the SNS/SQS topology
make build    # build the three service jars
make test     # run every test suite (Testcontainers needs Docker)
make demo     # run all three services and walk through the failure scenarios (prints PASS/FAIL)
make down     # stop (keeps data)   |   make reset   # stop and DELETE local data
```

| Service | Port | API docs |
|---|---|---|
| Account | 8080 | http://127.0.0.1:8080/swagger-ui.html |
| Transfer | 8081 | http://127.0.0.1:8081/swagger-ui.html |
| Notification | 8082 | (events only) |
| Mailpit UI | 8025 | http://127.0.0.1:8025 |

To run a service by hand: `export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test NEXTBANK_DB_PASSWORD=$(grep ^NEXTBANK_DB_PASSWORD .env | cut -d= -f2)`
then `java -jar services/<name>/target/*.jar --spring.profiles.active=local`. All ports are bound to loopback.

### What `make demo` demonstrates
Happy path and refused transfer · the same event delivered five extra times (one email only) · a poison message
dead-lettered without blocking healthy traffic · a dead-lettered event recovered by fixing the cause and
**redriving the DLQ** · the notification service stopped mid-flight (nothing lost) · the **broker stopped** while
accounts and transfers keep working and their events accumulate in the outboxes and flush on recovery · events
**lost by a topic with no subscribers, recovered by replaying the outbox** (already-delivered events cause no
duplicate email).

## Testing approach
Unit tests for domain invariants, Testcontainers integration tests against real PostgreSQL, WireMock for the HTTP
client, a real Floci (SNS/SQS) and Mailpit for the messaging chain, REST Assured for the APIs, and ArchUnit for
architecture. Concurrency tests (200 concurrent transfers × 20 repetitions, double spending, opposing transfers,
racing workers) assert invariants rather than timings. Key safety properties were also verified by *mutation*:
deliberately breaking the code (e.g. removing a lock, a lease check or a transaction boundary) and confirming that
the suite fails.

## Known limitations
- The emulator is not AWS: IAM, FIFO ordering and filter policies are not exercised; nothing here has run on real AWS.
- "Published" means *accepted by SNS*, not *delivered*: SNS silently drops messages for a topic with no subscribers.
  The outbox keeps published rows so they can be **replayed safely** (consumers are idempotent); `make demo` shows
  it. Topology verification and reconciliation are not automated yet.
- Outbox rows are not purged yet; no alarms on DLQ depth, stuck transfers or outbox backlog.
- A transfer can remain `PENDING` for as long as the ledger is unreachable (by design, see above); there is no
  operator tooling to inspect or cancel it yet.
- `FUNDING` is a single hot row (simulated money creation serialises on it); transfers between customers do not
  touch it. It has not been benchmarked.
