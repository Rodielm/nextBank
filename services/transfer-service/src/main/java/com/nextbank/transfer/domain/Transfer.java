package com.nextbank.transfer.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * The transfer lifecycle. It never touches balances: money moves only inside the Account context.
 * States: PENDING -> COMPLETED | FAILED (both terminal). A risk-reviewed transfer also carries a {@link SagaStep}
 * while PENDING (ADR-0013). A technical failure is not a state change: the
 * transfer simply stays PENDING and is retried, because re-executing the ledger command is idempotent.
 */
public final class Transfer {

    private final UUID id;
    private final UUID idempotencyKey;
    private final UUID initiatedBy;
    private final String fingerprint;
    private final UUID fromAccountId;
    private final UUID toAccountId;
    private final Money amount;
    private final Instant createdAt;
    private TransferStatus status;
    private FailureCode failureCode;
    private UUID ledgerTransactionId;
    private Instant updatedAt;
    private SagaStep sagaStep;
    private FailureCode pendingFailure;

    private Transfer(UUID id, UUID idempotencyKey, UUID initiatedBy, String fingerprint, UUID fromAccountId,
            UUID toAccountId, Money amount, TransferStatus status, FailureCode failureCode, UUID ledgerTransactionId,
            Instant createdAt, Instant updatedAt, SagaStep sagaStep, FailureCode pendingFailure) {
        this.id = Objects.requireNonNull(id, "id");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        this.initiatedBy = Objects.requireNonNull(initiatedBy, "initiatedBy");
        this.fingerprint = Objects.requireNonNull(fingerprint, "fingerprint");
        this.fromAccountId = Objects.requireNonNull(fromAccountId, "fromAccountId");
        this.toAccountId = Objects.requireNonNull(toAccountId, "toAccountId");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = Objects.requireNonNull(status, "status");
        this.failureCode = failureCode;
        this.ledgerTransactionId = ledgerTransactionId;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.sagaStep = sagaStep;
        this.pendingFailure = pendingFailure;
        if ((sagaStep == SagaStep.RELEASE) != (pendingFailure != null) && status == TransferStatus.PENDING) {
            throw new InvalidTransferStateException("A transfer being released needs the failure to record, and only then");
        }
    }

    /** Accepts a new request. Validates what this context can know without asking the ledger. */
    public static Transfer accept(UUID id, UUID idempotencyKey, UUID initiatedBy, UUID fromAccountId,
            UUID toAccountId, Money amount, Instant now) {
        return accept(id, idempotencyKey, initiatedBy, fromAccountId, toAccountId, amount, now, false);
    }

    /** @param riskReviewed true to route the transfer through the reserve / assess / settle saga */
    public static Transfer accept(UUID id, UUID idempotencyKey, UUID initiatedBy, UUID fromAccountId,
            UUID toAccountId, Money amount, Instant now, boolean riskReviewed) {
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        if (Objects.equals(fromAccountId, toAccountId)) {
            throw new SameAccountException(fromAccountId);
        }
        return new Transfer(id, idempotencyKey, initiatedBy, fingerprint(fromAccountId, toAccountId, amount),
                fromAccountId, toAccountId, amount, TransferStatus.PENDING, null, null, now, now,
                riskReviewed ? SagaStep.RESERVE : null, null);
    }

    public static Transfer restore(UUID id, UUID idempotencyKey, UUID initiatedBy, String fingerprint,
            UUID fromAccountId, UUID toAccountId, Money amount, TransferStatus status, FailureCode failureCode,
            UUID ledgerTransactionId, Instant createdAt, Instant updatedAt) {
        return restore(id, idempotencyKey, initiatedBy, fingerprint, fromAccountId, toAccountId, amount, status,
                failureCode, ledgerTransactionId, createdAt, updatedAt, null, null);
    }

    public static Transfer restore(UUID id, UUID idempotencyKey, UUID initiatedBy, String fingerprint,
            UUID fromAccountId, UUID toAccountId, Money amount, TransferStatus status, FailureCode failureCode,
            UUID ledgerTransactionId, Instant createdAt, Instant updatedAt, SagaStep sagaStep,
            FailureCode pendingFailure) {
        return new Transfer(id, idempotencyKey, initiatedBy, fingerprint, fromAccountId, toAccountId, amount, status,
                failureCode, ledgerTransactionId, createdAt, updatedAt, sagaStep, pendingFailure);
    }

    /** Stable digest of the request content, used to tell an exact retry from a reused idempotency key. */
    public static String fingerprint(UUID from, UUID to, Money amount) {
        String canonical = from + "|" + to + "|" + amount.amount().toPlainString() + "|" + amount.currency();
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 is mandatory in every JRE
        }
    }

    public void complete(UUID ledgerTransactionId, Instant now) {
        requirePending("complete");
        this.ledgerTransactionId = Objects.requireNonNull(ledgerTransactionId, "ledgerTransactionId");
        this.status = TransferStatus.COMPLETED;
        this.updatedAt = now;
    }

    public void fail(FailureCode code, Instant now) {
        requirePending("fail");
        this.failureCode = Objects.requireNonNull(code, "code");
        this.status = TransferStatus.FAILED;
        this.updatedAt = now;
    }

    private void requirePending(String action) {
        if (status != TransferStatus.PENDING) {
            throw new InvalidTransferStateException("Cannot " + action + " a transfer that is already " + status);
        }
    }

    public boolean sameRequestAs(String otherFingerprint) {
        return fingerprint.equals(otherFingerprint);
    }

    public UUID id() { return id; }
    public UUID idempotencyKey() { return idempotencyKey; }
    /** The user (token subject) who requested the transfer and the only non-admin who may read it. */
    public UUID initiatedBy() { return initiatedBy; }
    public String fingerprint() { return fingerprint; }
    public UUID fromAccountId() { return fromAccountId; }
    public UUID toAccountId() { return toAccountId; }
    public Money amount() { return amount; }
    public TransferStatus status() { return status; }
    public FailureCode failureCode() { return failureCode; }
    public UUID ledgerTransactionId() { return ledgerTransactionId; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
    /** The saga step while PENDING (null for a transfer on the plain path, and meaningless once terminal). */
    public SagaStep sagaStep() { return sagaStep; }
    /** Set only while RELEASING: the failure to record once the held funds are back. */
    public FailureCode pendingFailure() { return pendingFailure; }
    public boolean isRiskReviewed() { return sagaStep != null; }
}
