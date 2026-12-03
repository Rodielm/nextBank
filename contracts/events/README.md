# Event contracts

Domain events published by nextBank services. Each service owns the events it emits; consumers depend on
these documents, never on the producer's code.

## Envelope (all events)

| Field | Type | Notes |
|---|---|---|
| `eventId` | UUID | Unique per event. **The idempotency key for consumers.** |
| `eventType` | string | e.g. `TransferCompleted`. Also sent as the SNS/SQS message attribute `eventType`. |
| `eventVersion` | integer | Major version of the `data` shape. |
| `source` | string | Producing service. |
| `occurredAt` | ISO-8601 UTC | When the business fact happened (not when it was published). |
| `correlationId` | string, optional | Trace id of the originating request. |
| `data` | object | Event-specific payload, see the examples. |

## Rules

- Delivery is **at-least-once and unordered**: a consumer must tolerate duplicates and out-of-order arrival.
- **Compatible changes** (no version bump): adding an optional field to `data`. Consumers must ignore unknown fields.
- **Breaking changes** (renaming/removing a field, changing a type or meaning): publish a new `eventVersion`
  (a new folder, e.g. `v2/`) and keep emitting the old one until every consumer has migrated.
- Money is a decimal **string** plus a currency, never a number.

## Who an event is about

`TransferCompleted` and `TransferFailed` carry `data.initiatedBy`: the user (identity-provider subject) who requested
the transfer. It is the recipient of a failure notice, which is NOT necessarily the owner of the source account (a
user may try to move money out of an account that is not theirs). It is optional for consumers: events published
before it existed lack it, and a consumer must fall back gracefully.

## Customer events

`CustomerRegistered` and `CustomerEmailChanged` carry the customer's current `fullName` and `email` in full (state,
not a delta), so a consumer that missed or reordered an earlier event still converges on the latest one it sees. The
data is fictional; in a real system these events would carry personal data and need encryption in transit and at
rest plus a retention policy (see the threat model).

`CustomerBlocked` and `CustomerUnblocked` carry only the `customerId`; the event type is the state. A consumer keeps
the state of the event with the **newest `occurredAt`** per customer and ignores older ones, so redelivery and
reordering are harmless. account-service consumes them to refuse outgoing money and new accounts for a blocked
customer (ADR-0015); the change takes effect after the event is delivered (seconds), not instantly.

## Enumerated values

`TransferFailed.data.failureCode` is currently one of `INSUFFICIENT_FUNDS`, `ACCOUNT_NOT_FOUND`,
`ACCOUNT_NOT_ACTIVE`, `REJECTED_BY_LEDGER`, `NOT_AUTHORIZED`, `LEDGER_PROTOCOL_ERROR`, `RISK_REJECTED` (a risk-reviewed
transfer the risk service refused) and `HOLD_EXPIRED` (the reserved funds were no longer held when needed). `CUSTOMER_BLOCKED` (the
sender is blocked) was added the same way. The three last ones were added without a version bump, exactly as this rule allows.
New codes may be added without a version bump, so **a consumer must treat an unknown code as a generic failure**
(the notification service does).

## Files

`v1/*.example.json` are golden examples. Producer tests assert that their serialised events have exactly the same
structure; consumer tests parse the same files. Changing a shape breaks one side's build instead of production.
