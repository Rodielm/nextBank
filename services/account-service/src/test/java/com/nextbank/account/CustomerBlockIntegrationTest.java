package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.CustomerBlockService;
import com.nextbank.account.application.CustomerBlockedException;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.HoldService;
import com.nextbank.account.application.TransferService;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** A blocked customer cannot send money or open accounts; receiving is unaffected (ADR-0015). Real PostgreSQL. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class CustomerBlockIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");
    static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    @Autowired AccountLifecycleService lifecycle;
    @Autowired FundingService funding;
    @Autowired TransferService transfers;
    @Autowired HoldService holds;
    @Autowired CustomerBlockService blocks;
    @Autowired JdbcTemplate jdbc;

    record Owned(AccountId id, UUID owner) {}

    private Owned account(String funded) {
        UUID owner = UUID.randomUUID();
        AccountId id = lifecycle.open(Callers.ADMIN, new CustomerId(owner), EUR).id();
        if (!funded.equals("0")) {
            funding.fund(Callers.ADMIN, UUID.randomUUID(), id, Money.eur(funded));
        }
        return new Owned(id, owner);
    }

    private BigDecimal balance(AccountId id) {
        return jdbc.queryForObject("select balance from account where id = ?", BigDecimal.class, id.value());
    }

    @Test
    void aBlockedCustomerCannotOpenAnAccountEvenForAnAdmin() {
        UUID customer = UUID.randomUUID();
        blocks.apply(customer, true, T0);
        assertThatThrownBy(() -> lifecycle.open(Callers.ADMIN, new CustomerId(customer), EUR))
                .isInstanceOf(CustomerBlockedException.class);
        assertThatThrownBy(() -> lifecycle.open(Callers.customer(customer), new CustomerId(customer), EUR))
                .isInstanceOf(CustomerBlockedException.class);
        assertThat(jdbc.queryForObject("select count(*) from account where customer_id = ?", Integer.class, customer))
                .isZero();
    }

    @Test
    void aBlockedCustomerCannotStartATransferOrAHoldButStillReceivesMoney() {
        Owned alice = account("100.00"), bob = account("50.00");
        blocks.apply(alice.owner(), true, T0);

        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), alice.id(), bob.id(), Money.eur("10.00")))
                .isInstanceOf(CustomerBlockedException.class);
        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, UUID.randomUUID(), alice.id(), bob.id(), Money.eur("10.00"), alice.owner()))
                .isInstanceOf(CustomerBlockedException.class);
        assertThat(balance(alice.id())).isEqualByComparingTo("100.00");
        assertThat(jdbc.queryForObject("select reserved from account where id = ?", BigDecimal.class, alice.id().value()))
                .isEqualByComparingTo("0");

        // the other direction is unaffected: money may still arrive
        TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), bob.id(), alice.id(), Money.eur("20.00"));
        assertThat(balance(alice.id())).isEqualByComparingTo("120.00");
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }

    @Test
    void retryingAnOperationThatAlreadyHappenedStillReplaysAfterTheBlock() {
        Owned alice = account("100.00"), bob = account("0");
        UUID transfer = UUID.randomUUID(), hold = UUID.randomUUID();
        TestLedger.transfer(transfers, jdbc, transfer, alice.id(), bob.id(), Money.eur("10.00"));
        holds.reserve(Callers.LEDGER, hold, alice.id(), bob.id(), Money.eur("5.00"), alice.owner());

        blocks.apply(alice.owner(), true, T0);

        // The orchestrator retrying after a timeout must not turn a done operation into a failure.
        assertThat(TestLedger.transfer(transfers, jdbc, transfer, alice.id(), bob.id(), Money.eur("10.00")).replayed()).isTrue();
        assertThat(holds.reserve(Callers.LEDGER, hold, alice.id(), bob.id(), Money.eur("5.00"), alice.owner()).replayed()).isTrue();
        assertThat(balance(alice.id())).isEqualByComparingTo("90.00");
    }

    @Test
    void unblockingRestoresEverything() {
        Owned alice = account("100.00"), bob = account("0");
        blocks.apply(alice.owner(), true, T0);
        blocks.apply(alice.owner(), false, T0.plusSeconds(5));
        TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), alice.id(), bob.id(), Money.eur("10.00"));
        assertThat(balance(bob.id())).isEqualByComparingTo("10.00");
    }

    @Test
    void eventsAreIdempotentAndAStaleOrReorderedOneCannotMoveTheStateBackwards() {
        UUID customer = UUID.randomUUID();
        blocks.apply(customer, true, T0.plusSeconds(10));
        blocks.apply(customer, true, T0.plusSeconds(10));               // duplicate delivery
        blocks.apply(customer, false, T0.plusSeconds(5));               // older unblock arriving late
        assertThatThrownBy(() -> blocks.requireNotBlocked(new CustomerId(customer))).isInstanceOf(CustomerBlockedException.class);

        blocks.apply(customer, false, T0.plusSeconds(20));              // newer unblock wins
        blocks.requireNotBlocked(new CustomerId(customer));
        blocks.apply(customer, true, T0.plusSeconds(15));               // older block arriving late
        blocks.requireNotBlocked(new CustomerId(customer));
    }

    @Test
    void anUnknownCustomerIsNotBlocked() {
        blocks.requireNotBlocked(new CustomerId(UUID.randomUUID()));
    }
}
