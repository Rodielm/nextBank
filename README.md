# NexusBank

An educational, production-inspired distributed banking platform (simulated money, fictional customers).
It explores Java 21 concurrency, event-driven design, AWS integration and financial correctness.

> **Status: Phase 1 (foundation) in progress.** Nothing below is a finished capability unless marked *implemented*.

## Implemented
- Local infrastructure via Docker Compose: PostgreSQL 17 (one database and role per service), Mailpit, Floci (local SQS/SNS/S3 emulator, port 4566).

## Planned
Account/ledger service, transfer service, outbox + SNS/SQS events, notification service. See the roadmap once published.

## Prerequisites
Docker with Compose, Java 21, `make`, `openssl`.

## Run locally
```bash
make up      # creates .env with random dev passwords, starts Postgres and Mailpit
make ps
make down    # stop, keep data
make reset   # stop and delete data
```
Mailpit UI: http://127.0.0.1:8025. Ports are bound to loopback only.
