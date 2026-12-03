# nextBank

[![CI](https://github.com/Rodielm/nextBank/actions/workflows/ci.yml/badge.svg)](https://github.com/Rodielm/nextBank/actions/workflows/ci.yml)

**A small bank you can run on your own computer.** Sign in, open an account, send money to someone else, and watch what
happens when things go wrong: a service stops, a transfer looks suspicious, the network fails halfway.

> **Everything here is pretend.** The money is simulated, the customers are fictional, and nothing is connected to a real
> bank or to the real AWS. nextBank is a learning project about building banking software that stays correct.

![The customer's home page](assets/screenshots/02-dashboard.png)

## What can you do with it?

**As a customer** you can
- sign in securely (no password is ever typed into nextBank itself);
- register a profile and open accounts;
- see, for each account, the **balance**, the money **on hold** and what is **available**;
- send money to another account and follow the transfer until it is **completed** or **failed**, with the reason in plain words;
- receive an **email** about every transfer.

**As an operator** you can
- see the customers, block or unblock them;
- freeze or close an account and add simulated money to it.

## Sending money, in plain words

- **Small transfers** (under 1 000.00 EUR) are made immediately.
- **Large transfers** (1 000.00 EUR or more) are first **set aside** in your account, then **checked** by a separate
  security service, and only then **moved**. If the check says no, or something takes too long, the money is released and
  you are told why. While a transfer is being checked, that money cannot be spent twice.
- **If a service stops in the middle**, nothing is lost and nothing is paid twice. The transfer waits and continues when
  the service comes back. That is the heart of the project, and the demos below show it happening.

| A transfer that finished | A transfer that was refused |
|---|---|
| ![Completed](assets/screenshots/03-transfer-completed.png) | ![Refused](assets/screenshots/04-transfer-refused.png) |

![The operator's view](assets/screenshots/05-operator-accounts.png)

## Try it on your computer

You need **Docker** (with Compose), **Java 21**, **Node.js 24 or newer** and `make`, `curl`, `jq`.

```bash
git clone https://github.com/Rodielm/nextBank.git && cd nextBank
make up                   # starts the database, sign-in service, email inbox and AWS emulator (creates a private .env)
make build                # builds the five services (a few minutes the first time)
(cd frontend && npm ci)   # installs the web app
make run                  # starts everything; leave it running
```

Then open **http://127.0.0.1:4200**. Press `Ctrl-C` in that terminal to stop everything; `make down` stops the
infrastructure (your data is kept) and `make reset` deletes it.

**Who can sign in?** `alice`, `bob`, `carol`, `dave`, `erin` and `frank` are customers, and `ops` is the operator. They all
share one password, generated for you on your machine:

```bash
grep NEXTBANK_DEMO_PASSWORD .env
```

### A five-minute walk-through

1. Sign in as **alice** → *Profile*: register a name and an email → *Accounts*: **open an account**.
2. In a private window sign in as **bob**, register and open an account too. Copy his account number.
3. Sign in as **ops** → *Customers* → *Accounts* next to alice → **Add money** (for example 5000.00).
4. As alice, **New transfer**: send 25.00 to bob's account number. It completes in a moment.
5. Now send **1500.00**: you will see it go through the extra security check.
6. Try **10000.01**: the security check refuses it and your money comes back.
7. Open **http://127.0.0.1:8025**: the emails about those transfers are in that inbox.

## Watch it survive failures

Each of these starts the real services, breaks things on purpose and prints `PASS` or `FAIL` for every check.

| Command | What it shows |
|---|---|
| `make demo-block` | An operator blocks a customer: they can no longer send money or open accounts, can still receive money, and are restored when unblocked. |
| `make demo-saga` | Large transfers: checked and approved, refused and refunded, the security service going down, a service killed with `kill -9` mid-transfer, and a hold that expires. |
| `make demo` | Emails: the same message delivered many times (one email only), a broken message that does not block the rest, the message broker going down, and recovery. |
| `make demo-security` | Attacks that must fail: forged and expired tokens, reading someone else's data, normal users doing operator things. |
| `make e2e` | The whole web app driven by a **real browser** (needs `npx playwright install chromium` in `frontend/` once). |
| `make test` | Every test suite of every service. |

## What it is built with

Java 21 and Spring Boot (five small services, each with its own PostgreSQL database), Angular 22 for the web app,
Keycloak for sign-in, and an AWS emulator (SNS and SQS) for messaging, all started with Docker Compose. Tests run against
real PostgreSQL and a real Keycloak using Testcontainers.

## Is it a real bank?

No, and it is honest about it. It is **not hardened for production**: it runs on your own machine without encryption in
transit, tokens cannot be revoked, and it has never run on real AWS. The list of known limits is in
[TECHNICAL.md](TECHNICAL.md#known-limitations).

## Where to go next

- **[TECHNICAL.md](TECHNICAL.md)**: architecture, every service, delivery guarantees, security model, ports, the demos in
  detail and the known limitations. Start here if you want to read or change the code.
- [frontend/README.md](frontend/README.md): how the web app signs in and talks to the services.
- [contracts/events](contracts/events): the messages the services send to each other.

Released under the [MIT License](LICENSE).
