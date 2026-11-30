package com.nextbank.account.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JournalTransactionTest {

    static final Currency EUR = Currency.getInstance("EUR");
    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    final AccountId a = AccountId.newId();
    final AccountId b = AccountId.newId();

    private JournalTransaction journal(LedgerEntry... entries) {
        return JournalTransaction.of(UUID.randomUUID(), JournalType.FUNDING, EUR, NOW, List.of(entries));
    }

    @Test
    void acceptsBalancedEntries() {
        JournalTransaction tx = journal(LedgerEntry.of(a, Money.eur("25.00")), LedgerEntry.of(b, Money.eur("-25.00")));
        assertThat(tx.entries()).hasSize(2);
    }

    @Test
    void acceptsMultiLegBalancedJournal() {
        assertThat(journal(LedgerEntry.of(a, Money.eur("-10.00")), LedgerEntry.of(b, Money.eur("9.99")),
                LedgerEntry.of(AccountId.newId(), Money.eur("0.01")))).isNotNull();
    }

    @Test
    void rejectsUnbalancedEntries() {
        assertThatThrownBy(() -> journal(LedgerEntry.of(a, Money.eur("25.00")), LedgerEntry.of(b, Money.eur("-24.99"))))
                .isInstanceOf(InvalidJournalException.class).hasMessageContaining("unbalanced");
    }

    @Test
    void rejectsFewerThanTwoEntries() {
        assertThatThrownBy(() -> journal(LedgerEntry.of(a, Money.eur("1.00")))).isInstanceOf(InvalidJournalException.class);
        assertThatThrownBy(() -> journal()).isInstanceOf(InvalidJournalException.class);
    }

    @Test
    void rejectsZeroEntriesAndForeignCurrencies() {
        assertThatThrownBy(() -> LedgerEntry.of(a, Money.eur("0"))).isInstanceOf(InvalidJournalException.class);
        assertThatThrownBy(() -> journal(LedgerEntry.of(a, Money.of("1.00", "USD")), LedgerEntry.of(b, Money.of("-1.00", "USD"))))
                .isInstanceOf(InvalidJournalException.class);
    }

    @Test
    void entriesAreImmutableAfterConstruction() {
        JournalTransaction tx = journal(LedgerEntry.of(a, Money.eur("1.00")), LedgerEntry.of(b, Money.eur("-1.00")));
        assertThatThrownBy(() -> tx.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void directionFollowsSign() {
        assertThat(LedgerEntry.of(a, Money.eur("1.00")).direction()).isEqualTo(EntryDirection.CREDIT);
        assertThat(LedgerEntry.of(a, Money.eur("-1.00")).direction()).isEqualTo(EntryDirection.DEBIT);
    }
}
