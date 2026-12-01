package com.nextbank.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferTest {

    static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    static final Instant T1 = Instant.parse("2026-01-01T00:00:05Z");
    final UUID from = UUID.randomUUID();
    final UUID to = UUID.randomUUID();

    private Transfer pending() {
        return Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), from, to, Money.eur("10.00"), T0);
    }

    @Test
    void startsPendingWithNoOutcome() {
        Transfer t = pending();
        assertThat(t.status()).isEqualTo(TransferStatus.PENDING);
        assertThat(t.failureCode()).isNull();
        assertThat(t.ledgerTransactionId()).isNull();
        assertThat(t.createdAt()).isEqualTo(T0).isEqualTo(t.updatedAt());
    }

    @Test
    void rejectsNonPositiveAmountsAndSameAccount() {
        assertThatThrownBy(() -> Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), from, to, Money.eur("0"), T0))
                .isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), from, to, Money.eur("-1"), T0))
                .isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), from, from, Money.eur("1"), T0))
                .isInstanceOf(SameAccountException.class);
    }

    @Test
    void completesOnceWithTheLedgerTransactionId() {
        Transfer t = pending();
        UUID tx = UUID.randomUUID();
        t.complete(tx, T1);
        assertThat(t.status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(t.ledgerTransactionId()).isEqualTo(tx);
        assertThat(t.updatedAt()).isEqualTo(T1);
        assertThat(t.status().isTerminal()).isTrue();
    }

    @Test
    void failsWithADefinitiveReason() {
        Transfer t = pending();
        t.fail(FailureCode.INSUFFICIENT_FUNDS, T1);
        assertThat(t.status()).isEqualTo(TransferStatus.FAILED);
        assertThat(t.failureCode()).isEqualTo(FailureCode.INSUFFICIENT_FUNDS);
        assertThat(t.ledgerTransactionId()).isNull();
    }

    @Test
    void terminalStatesAreFinal() {
        Transfer done = pending();
        done.complete(UUID.randomUUID(), T1);
        assertThatThrownBy(() -> done.fail(FailureCode.REJECTED_BY_LEDGER, T1)).isInstanceOf(InvalidTransferStateException.class);
        assertThatThrownBy(() -> done.complete(UUID.randomUUID(), T1)).isInstanceOf(InvalidTransferStateException.class);

        Transfer failed = pending();
        failed.fail(FailureCode.ACCOUNT_NOT_FOUND, T1);
        assertThatThrownBy(() -> failed.complete(UUID.randomUUID(), T1)).isInstanceOf(InvalidTransferStateException.class);
        assertThatThrownBy(() -> failed.fail(FailureCode.ACCOUNT_NOT_FOUND, T1)).isInstanceOf(InvalidTransferStateException.class);
    }

    @Test
    void fingerprintIdentifiesTheRequestContent() {
        String base = Transfer.fingerprint(from, to, Money.eur("10.00"));
        assertThat(base).hasSize(64).isEqualTo(Transfer.fingerprint(from, to, Money.eur("10"))); // scale-insensitive
        assertThat(base).isNotEqualTo(Transfer.fingerprint(from, to, Money.eur("10.01")));
        assertThat(base).isNotEqualTo(Transfer.fingerprint(to, from, Money.eur("10.00")));
        assertThat(base).isNotEqualTo(Transfer.fingerprint(from, to, Money.of("10.00", "USD")));
        assertThat(pending().sameRequestAs(base)).isTrue();
    }
}
