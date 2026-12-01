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
    KC{{Keycloak<br/>OIDC / JWT}}
    subgraph services
        T[Transfer Service :8081]
        A[Account Service :8080<br/>authoritative ledger]
        C[Customer Service :8083]
        N[Notification Service :8082]
    end
    subgraph aws["AWS (emulated locally by Floci)"]
        SNS1[[SNS account-events]]
        SNS2[[SNS transfer-events]]
        SNS3[[SNS customer-events]]
        Q[[SQS notification-events]]
        DLQ[[DLQ]]
    end
    client -->|login: Authorization Code + PKCE| KC
    client -->|"POST /transfers 202<br/>(bearer token)"| T
    client -->|"accounts (bearer token)"| A
    T -->|"client credentials"| KC
    T -->|"idempotent ledger command<br/>(service token, timeout, circuit breaker)"| A
    A -->|outbox relay| SNS1
    T -->|outbox relay| SNS2
    SNS1 --> Q
    SNS2 --> Q
    SNS3 --> Q
    C -->|outbox relay| SNS3
    client -->|"profile (bearer token)"| C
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

**Customer Service** — who the customers are.
- A customer registers or updates their own profile with `PUT /api/v1/customers/me` (idempotent; the id is the
  token subject, never a request parameter, so there is no id to tamper with). Operators list, read, block and
  unblock profiles under `/api/v1/admin/customers`.
- One profile per email address, enforced by a unique index; concurrent registrations of the same address let
  exactly one win and answer the rest with a deliberately generic 409.
- Publishes `CustomerRegistered` / `CustomerEmailChanged` through a transactional outbox.

**Notification Service** — event consumer.
- Consumes the events from SQS, **idempotent** (inbox keyed by `eventId`), tolerant of out-of-order delivery
  (retry with exponential backoff and jitter, then dead-letter queue).
- Queues emails durably and sends them over SMTP (Mailpit locally); delivery state is tracked per notification.
- Recipient addresses come from a local projection of the customer events (the newest address wins even when events
  arrive out of order). A customer whose profile it has not heard of gets a synthetic, undeliverable fallback.

**Security** (OAuth 2.0 resource servers behind Keycloak)
- Every request needs a bearer JWT whose **signature, issuer, expiry and audience** are validated. Anything not
  explicitly allowed is denied (fail closed). Tokens for one service are useless at another.
- **Roles**: `customer` (acts on their own data), `admin` (operator: creates simulated money, administers accounts,
  reads transfers; cannot initiate one), and a `ledger-client` service role for the internal ledger API.
- **Object-level authorisation**: a customer reading someone else's account or transfer gets the *same* 404 as for
  one that does not exist, so ids cannot be enumerated. Moving money out of an account you do not own is refused **by
  the ledger itself**, which checks the owner on its own data instead of trusting the caller; the transfer ends
  `FAILED / NOT_AUTHORIZED`.
- Idempotency keys are scoped **per user**, so one customer can never receive, or learn about, another's request.
- The Transfer Service authenticates **as a service** (client credentials) and states on whose behalf it acts; an
  identity-provider outage delays transfers, it never fails them.
- Dedicated **audit log** of allowed/denied decisions (identifiers only, never tokens). Secrets are generated locally
  into a git-ignored `.env`; none is committed.

**Cross-cutting**
- Event contracts in [`contracts/events`](contracts/events), checked by producers and consumer.
- Correlation id propagated across HTTP, the asynchronous worker and every log line.
- ArchUnit rules enforce the hexagonal boundaries; the application layers of transfer and notification are free of
  framework code.

## Planned (not built yet)
Fund reservations and a risk/settlement saga,
statements (PDF/S3), scheduled transfers, Angular dashboard, Kafka comparison, virtual-thread/CompletableFuture
benchmarks, OpenTelemetry/Prometheus/Grafana, Terraform and any real AWS deployment.

## Delivery guarantees (what is and is not promised)
- Messaging is **at-least-once and unordered**. Nothing here claims exactly-once.
- Consumers are *effectively-once per consumer database* (idempotent inbox). An email can in rare crash windows be
  sent twice; it carries a stable `Message-ID`.

## Run it locally

Prerequisites: Docker with Compose, Java 21, `make`, `openssl`, and for the demos `curl`, `jq`, `psql`, `aws`, `uuidgen`.

```bash
make up       # PostgreSQL (one DB + role per service), Mailpit, Floci, Keycloak; generates secrets; creates SNS/SQS
make build    # build the service jars
make test     # run every test suite (Testcontainers needs Docker)
make demo     # event-driven failure scenarios on the real services (prints PASS/FAIL)
make demo-security   # try to break the security: forged tokens, privilege escalation, BOLA, theft, PKCE
make down     # stop (keeps data)   |   make reset   # stop and DELETE local data
```

| Service | Port | API docs |
|---|---|---|
| Account | 8080 | http://127.0.0.1:8080/swagger-ui.html |
| Transfer | 8081 | http://127.0.0.1:8081/swagger-ui.html |
| Customer | 8083 | http://127.0.0.1:8083/swagger-ui.html |
| Notification | 8082 | (events only) |
| Mailpit UI | 8025 | http://127.0.0.1:8025 |
| Keycloak | 8180 | http://127.0.0.1:8180 (admin password in `.env`) |

### Demo identities
The realm ships fictional users, all with the generated `NEXTBANK_DEMO_PASSWORD` from `.env`: customers `alice`, `bob`,
`carol`, `dave`, `erin`, `frank`, and the operator `ops` (admin). Get a token with `scripts/kc-token.sh user alice`
and call the APIs with `Authorization: Bearer <token>` (tokens last 5 minutes). The `nextbank-demo-cli` client that
allows this password grant exists **for local scripts and tests only**; the web client uses Authorization Code + PKCE.

To run a service by hand: `export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test TRANSFER_CLIENT_SECRET=$(grep ^TRANSFER_CLIENT_SECRET .env | cut -d= -f2) NEXTBANK_DB_PASSWORD=$(grep ^NEXTBANK_DB_PASSWORD .env | cut -d= -f2)`
then `java -jar services/<name>/target/*.jar --spring.profiles.active=local`. All ports are bound to loopback.

### What `make demo` demonstrates
Happy path and refused transfer · the same event delivered five extra times (one email only) · a poison message
dead-lettered without blocking healthy traffic · a dead-lettered event recovered by fixing the cause and
**redriving the DLQ** · the notification service stopped mid-flight (nothing lost) · the **broker stopped** while
accounts and transfers keep working and their events accumulate in the outboxes and flush on recovery · events
**lost by a topic with no subscribers, recovered by replaying the outbox** (already-delivered events cause no
duplicate email).

### What `make demo-security` demonstrates
Tampered, unsigned, expired and wrong-audience tokens refused · a customer cannot create money, open an account in
someone else's name or use admin and internal endpoints · reading another customer's account, history or transfer
returns the same 404 as a missing one · **a customer tries to move money out of another's account through the whole
real chain and the ledger refuses** (and a forged `initiatedBy` in the body is ignored) · Authorization Code + PKCE:
a stolen code is useless without the verifier, codes are single use, PKCE is mandatory · no token or secret in logs or
in the repository.

## Testing approach
Unit tests for domain invariants, Testcontainers integration tests against real PostgreSQL, WireMock for the HTTP
client, a real Floci (SNS/SQS) and Mailpit for the messaging chain, REST Assured for the APIs, and ArchUnit for
architecture. Concurrency tests (200 concurrent transfers × 20 repetitions, double spending, opposing transfers,
racing workers) assert invariants rather than timings. Security is tested at three levels: fast tests with locally
signed tokens (every kind of invalid token, every role, ownership), Testcontainers tests against a **real Keycloak**
importing the project's own realm, and the end-to-end demo above. Key safety properties were also verified by *mutation*:
deliberately breaking the code (e.g. removing a lock, a lease check or a transaction boundary) and confirming that
the suite fails.

## Known limitations
- **Security is not production-grade**: no TLS or mTLS (loopback only), no token revocation (5-minute tokens are the
  only bound), no rate limiting, public Swagger UI, **unsigned events** (whoever can write to the queue can make the
  notification service send an email), Keycloak runs in `start-dev` mode, and the audit log is a plain log stream.
- The emulator is not AWS: IAM, FIFO ordering and filter policies are not exercised; nothing here has run on real AWS.
- "Published" means *accepted by SNS*, not *delivered*: SNS silently drops messages for a topic with no subscribers.
  The outbox keeps published rows so they can be **replayed safely** (consumers are idempotent); `make demo` shows
  it. Topology verification and reconciliation are not automated yet.
- Outbox rows are not purged yet; no alarms on DLQ depth, stuck transfers or outbox backlog.
- A transfer can remain `PENDING` for as long as the ledger is unreachable (by design, see above); there is no
  operator tooling to inspect or cancel it yet.
- `FUNDING` is a single hot row (simulated money creation serialises on it); transfers between customers do not
  touch it. It has not been benchmarked.
