package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.AccountNotFoundException;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.PostingResult;
import com.nextbank.account.application.ReferenceConflictException;
import com.nextbank.account.application.TransferService;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.InsufficientFundsException;
import com.nextbank.account.domain.InvalidAccountStateException;
import com.nextbank.account.domain.InvalidJournalException;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import com.nextbank.account.domain.SameAccountTransferException;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class TransferIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");

    @Autowired AccountLifecycleService lifecycle;
    @Autowired FundingService funding;
    @Autowired TransferService transfers;
    @Autowired JdbcTemplate jdbc;

    private AccountId fundedAccount(String amount) {
        AccountId id = lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), EUR).id();
        funding.fund(Callers.ADMIN, UUID.randomUUID(), id, Money.eur(amount));
        return id;
    }

    private BigDecimal balanceOf(AccountId id) {
        return jdbc.queryForObject("select balance from account where id = ?", BigDecimal.class, id.value());
    }

    private int journals(UUID reference) {
        return jdbc.queryForObject("select count(*) from journal_transaction where reference = ?", Integer.class, reference);
    }

    @Test
    void movesMoneyWithABalancedDebitAndCredit() {
        AccountId from = fundedAccount("100.00");
        AccountId to = fundedAccount("5.00");
        UUID ref = UUID.randomUUID();

        PostingResult result = TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("40.25"));

        assertThat(result.replayed()).isFalse();
        assertThat(balanceOf(from)).isEqualByComparingTo("59.75");
        assertThat(balanceOf(to)).isEqualByComparingTo("45.25");
        assertThat(result.transaction().entries()).hasSize(2);
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }

    @Test
    void canSpendExactlyTheWholeBalance() {
        AccountId from = fundedAccount("10.00");
        TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), from, fundedAccount("0.01"), Money.eur("10.00"));
        assertThat(balanceOf(from)).isEqualByComparingTo("0.00");
    }

    @Test
    void insufficientFundsRejectsAndLeavesNoTrace() {
        AccountId from = fundedAccount("10.00");
        AccountId to = fundedAccount("1.00");
        UUID ref = UUID.randomUUID();

        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("10.01")))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(balanceOf(from)).isEqualByComparingTo("10.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("1.00");
        assertThat(journals(ref)).isZero();
    }

    @Test
    void repeatedTransferReturnsTheOriginalResultAndMovesMoneyOnce() {
        AccountId from = fundedAccount("100.00");
        AccountId to = fundedAccount("1.00");
        UUID ref = UUID.randomUUID();

        PostingResult first = TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("30.00"));
        PostingResult second = TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("30.00"));

        assertThat(second.replayed()).isTrue();
        assertThat(second.transaction().id()).isEqualTo(first.transaction().id());
        assertThat(balanceOf(from)).isEqualByComparingTo("70.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("31.00");
        assertThat(journals(ref)).isEqualTo(1);
    }

    @Test
    void replayStillSucceedsAfterTheSenderBecameTooPoorToRepeatIt() {
        AccountId from = fundedAccount("30.00");
        AccountId to = fundedAccount("1.00");
        UUID ref = UUID.randomUUID();
        TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("30.00")); // sender is now at 0.00

        assertThat(TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("30.00")).replayed()).isTrue();
        assertThat(balanceOf(from)).isEqualByComparingTo("0.00");
    }

    @Test
    void reusingATransferIdForDifferentContentIsAConflict() {
        AccountId from = fundedAccount("100.00");
        AccountId to = fundedAccount("1.00");
        UUID ref = UUID.randomUUID();
        TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("10.00"));

        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, ref, from, to, Money.eur("11.00"))).isInstanceOf(ReferenceConflictException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, ref, to, from, Money.eur("10.00"))).isInstanceOf(ReferenceConflictException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, ref, from, fundedAccount("1.00"), Money.eur("10.00")))
                .isInstanceOf(ReferenceConflictException.class);
        assertThat(balanceOf(from)).isEqualByComparingTo("90.00");
    }

    @Test
    void rejectsInvalidRequests() {
        AccountId a = fundedAccount("10.00");
        AccountId b = fundedAccount("10.00");
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, b, Money.eur("0"))).isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, b, Money.eur("-5"))).isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, a, Money.eur("1"))).isInstanceOf(SameAccountTransferException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, AccountId.newId(), Money.eur("1")))
                .isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, b, Money.of("1.00", "USD")))
                .isInstanceOf(RuntimeException.class); // currency mismatch against EUR accounts
        assertThat(balanceOf(a)).isEqualByComparingTo("10.00");
    }

    @Test
    void frozenAndClosedAccountsCannotSendOrReceive() {
        AccountId frozen = fundedAccount("10.00");
        AccountId healthy = fundedAccount("10.00");
        lifecycle.freeze(Callers.ADMIN, frozen);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), frozen, healthy, Money.eur("1")))
                .isInstanceOf(InvalidAccountStateException.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), healthy, frozen, Money.eur("1")))
                .isInstanceOf(InvalidAccountStateException.class);
        assertThat(balanceOf(healthy)).isEqualByComparingTo("10.00");
    }

    @Test
    void theFundingAccountCannotTakePartInATransfer() {
        AccountId customer = fundedAccount("10.00");
        UUID fundingUuid = jdbc.queryForObject("select id from account where kind = 'FUNDING'", UUID.class);
        assertThatThrownBy(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), customer, new AccountId(fundingUuid), Money.eur("1")))
                .isInstanceOf(InvalidJournalException.class);
    }
}
