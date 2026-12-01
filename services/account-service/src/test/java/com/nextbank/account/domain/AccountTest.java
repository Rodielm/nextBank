package com.nextbank.account.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.domain.InsufficientFundsException;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountTest {

    static final Currency EUR = Currency.getInstance("EUR");
    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private static Account open() {
        return Account.open(AccountId.newId(), new CustomerId(UUID.randomUUID()), EUR, NOW);
    }

    @Test
    void opensAsOpenWithZeroBalance() {
        Account a = open();
        assertThat(a.status()).isEqualTo(AccountStatus.OPEN);
        assertThat(a.balance()).isEqualTo(Money.zero(EUR));
        assertThat(a.kind()).isEqualTo(AccountKind.CUSTOMER);
    }

    @Test
    void appliesCreditsAndDebits() {
        Account a = open();
        a.apply(Money.eur("100.00"));
        a.apply(Money.eur("-30.50"));
        assertThat(a.balance()).isEqualTo(Money.eur("69.50"));
    }

    @Test
    void cannotSpendMoreThanBalance() {
        Account a = open();
        a.apply(Money.eur("10.00"));
        assertThatThrownBy(() -> a.apply(Money.eur("-10.01"))).isInstanceOf(InsufficientFundsException.class);
        assertThat(a.balance()).isEqualTo(Money.eur("10.00"));
        a.apply(Money.eur("-10.00")); // spending exactly the balance is allowed
        assertThat(a.balance().isZero()).isTrue();
    }

    @Test
    void rejectsOtherCurrencies() {
        assertThatThrownBy(() -> open().apply(Money.of("1.00", "USD"))).isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void frozenAccountRejectsMovementsUntilUnfrozen() {
        Account a = open();
        a.apply(Money.eur("5.00"));
        a.freeze();
        assertThatThrownBy(() -> a.apply(Money.eur("1.00"))).isInstanceOf(InvalidAccountStateException.class);
        assertThatThrownBy(() -> a.apply(Money.eur("-1.00"))).isInstanceOf(InvalidAccountStateException.class);
        a.unfreeze();
        a.apply(Money.eur("1.00"));
        assertThat(a.balance()).isEqualTo(Money.eur("6.00"));
    }

    @Test
    void illegalTransitionsAreRejected() {
        Account a = open();
        assertThatThrownBy(a::unfreeze).isInstanceOf(InvalidAccountStateException.class);
        a.freeze();
        assertThatThrownBy(a::freeze).isInstanceOf(InvalidAccountStateException.class);
        a.unfreeze();
        a.close();
        assertThatThrownBy(a::close).isInstanceOf(InvalidAccountStateException.class);
        assertThatThrownBy(a::freeze).isInstanceOf(InvalidAccountStateException.class);
        assertThatThrownBy(() -> a.apply(Money.eur("1.00"))).isInstanceOf(InvalidAccountStateException.class);
    }

    @Test
    void cannotCloseWithBalance() {
        Account a = open();
        a.apply(Money.eur("0.01"));
        assertThatThrownBy(a::close).isInstanceOf(InvalidAccountStateException.class);
        assertThat(a.status()).isEqualTo(AccountStatus.OPEN);
    }

    @Test
    void fundingAccountMayGoNegativeButCannotBeFrozenOrClosed() {
        Account f = Account.funding(AccountId.newId(), EUR, NOW);
        f.apply(Money.eur("-1000.00"));
        assertThat(f.balance()).isEqualTo(Money.eur("-1000.00"));
        assertThatThrownBy(f::freeze).isInstanceOf(InvalidAccountStateException.class);
        assertThatThrownBy(f::close).isInstanceOf(InvalidAccountStateException.class);
    }

    // ---- reservations (ADR-0013) ----

    @Test
    void reservedFundsAreNotAvailableAndCannotBeSpent() {
        Account a = open();
        a.apply(Money.eur("100.00"));
        a.reserve(Money.eur("70.00"));
        assertThat(a.balance()).isEqualTo(Money.eur("100.00"));
        assertThat(a.reserved()).isEqualTo(Money.eur("70.00"));
        assertThat(a.available()).isEqualTo(Money.eur("30.00"));
        assertThatThrownBy(() -> a.apply(Money.eur("-30.01"))).isInstanceOf(InsufficientFundsException.class);
        a.apply(Money.eur("-30.00"));
        assertThat(a.available()).isEqualTo(Money.eur("0.00"));
    }

    @Test
    void cannotReserveMoreThanAvailableAndNothingChangesWhenRefused() {
        Account a = open();
        a.apply(Money.eur("50.00"));
        a.reserve(Money.eur("20.00"));
        assertThatThrownBy(() -> a.reserve(Money.eur("30.01"))).isInstanceOf(InsufficientFundsException.class);
        assertThat(a.reserved()).isEqualTo(Money.eur("20.00"));
        a.reserve(Money.eur("30.00")); // exactly the rest
        assertThat(a.available()).isEqualTo(Money.eur("0.00"));
    }

    @Test
    void releaseGivesTheMoneyBackAndCannotReleaseMoreThanReserved() {
        Account a = open();
        a.apply(Money.eur("50.00"));
        a.reserve(Money.eur("20.00"));
        assertThatThrownBy(() -> a.release(Money.eur("20.01"))).isInstanceOf(InvalidAccountStateException.class);
        a.release(Money.eur("20.00"));
        assertThat(a.available()).isEqualTo(Money.eur("50.00"));
    }

    @Test
    void reservationNeedsAnOpenCustomerAccountButReleaseWorksWhenFrozen() {
        Account a = open();
        a.apply(Money.eur("50.00"));
        a.reserve(Money.eur("10.00"));
        a.freeze();
        assertThatThrownBy(() -> a.reserve(Money.eur("1.00"))).isInstanceOf(InvalidAccountStateException.class);
        a.release(Money.eur("10.00")); // a hold must always be resolvable
        assertThat(a.reserved()).isEqualTo(Money.eur("0.00"));
        assertThatThrownBy(() -> Account.funding(AccountId.newId(), EUR, NOW).reserve(Money.eur("1.00")))
                .isInstanceOf(InvalidAccountStateException.class);
    }

    @Test
    void creditsAreNeverBlockedByHolds() {
        Account a = open();
        a.apply(Money.eur("10.00"));
        a.reserve(Money.eur("10.00"));
        a.apply(Money.eur("5.00"));
        assertThat(a.available()).isEqualTo(Money.eur("5.00"));
    }
}
