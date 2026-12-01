package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.PostingResult;
import com.nextbank.account.application.TransferService;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.InsufficientFundsException;
import com.nextbank.account.domain.Money;
import com.nextbank.account.ConcurrentRunner.Outcome;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A-05. These tests run real concurrent transactions against PostgreSQL. They assert invariants, never
 * timing, so they stay valid on any machine. Money lives in the database; no JVM lock is involved.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class TransferConcurrencyIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");
    static final int THREADS = 16;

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

    private static <T> void assertOnlyExpectedErrors(List<Outcome<T>> outcomes) {
        List<Throwable> unexpected = outcomes.stream().filter(o -> !o.ok()).map(Outcome::error)
                .filter(e -> !(e instanceof InsufficientFundsException)).toList();
        assertThat(unexpected).as("anything other than a clean insufficient-funds rejection").isEmpty();
    }

    @RepeatedTest(20)
    void randomConcurrentTransfersNeverOverspendNorLoseMoney(RepetitionInfo info) throws Exception {
        List<AccountId> accounts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            accounts.add(fundedAccount("500.00"));
        }
        Random rnd = new Random(info.getCurrentRepetition());
        List<Callable<PostingResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            AccountId from = accounts.get(rnd.nextInt(accounts.size()));
            AccountId to;
            do {
                to = accounts.get(rnd.nextInt(accounts.size()));
            } while (to.equals(from));
            Money amount = new Money(BigDecimal.valueOf(1 + rnd.nextInt(40_000), 2), EUR); // 0.01 .. 400.00
            AccountId f = from, t = to;
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), f, t, amount));
        }

        List<Outcome<PostingResult>> outcomes = ConcurrentRunner.runAll(THREADS, tasks);

        assertOnlyExpectedErrors(outcomes);
        long succeeded = outcomes.stream().filter(Outcome::ok).count();
        BigDecimal total = accounts.stream().map(this::balanceOf).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).as("money among the 8 accounts is conserved").isEqualByComparingTo("4000.00");
        assertThat(accounts).allSatisfy(a -> assertThat(balanceOf(a)).isGreaterThanOrEqualTo(BigDecimal.ZERO));

        String in = accounts.stream().map(a -> "?").collect(Collectors.joining(","));
        Integer journals = jdbc.queryForObject("select count(distinct j.id) from journal_transaction j "
                + "join ledger_entry e on e.transaction_id = j.id where j.type = 'TRANSFER' and e.account_id in (" + in + ")",
                Integer.class, accounts.stream().map(AccountId::value).toArray());
        assertThat(journals.longValue()).as("exactly one journal per successful transfer").isEqualTo(succeeded);
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }

    @RepeatedTest(10)
    void doubleSpendingIsImpossible() throws Exception {
        AccountId source = fundedAccount("100.00");
        List<AccountId> targets = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            targets.add(lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), EUR).id());
        }
        List<Callable<PostingResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            AccountId target = targets.get(i % targets.size());
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), source, target, Money.eur("30.00")));
        }

        List<Outcome<PostingResult>> outcomes = ConcurrentRunner.runAll(THREADS, tasks);

        assertOnlyExpectedErrors(outcomes);
        assertThat(outcomes.stream().filter(Outcome::ok).count()).as("100.00 pays for exactly three 30.00 transfers").isEqualTo(3);
        assertThat(balanceOf(source)).isEqualByComparingTo("10.00");
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }

    @RepeatedTest(10)
    void opposingTransfersBetweenTheSameTwoAccountsNeverDeadlock() throws Exception {
        AccountId a = fundedAccount("10000.00");
        AccountId b = fundedAccount("10000.00");
        List<Callable<PostingResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, b, Money.eur("1.00")));
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), b, a, Money.eur("1.00")));
        }
        Collections.shuffle(tasks, new Random(7));

        List<Outcome<PostingResult>> outcomes = ConcurrentRunner.runAll(THREADS, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).as("no deadlock, lock timeout or other failure").isNull());
        assertThat(balanceOf(a)).isEqualByComparingTo("10000.00");
        assertThat(balanceOf(b)).isEqualByComparingTo("10000.00");
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }

    @RepeatedTest(5)
    void concurrentDuplicatesOfOneTransferMoveMoneyOnce() throws Exception {
        AccountId from = fundedAccount("100.00");
        AccountId to = fundedAccount("1.00");
        UUID transferId = UUID.randomUUID();
        List<Callable<PostingResult>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, transferId, from, to, Money.eur("10.00")));
        }

        List<Outcome<PostingResult>> outcomes = ConcurrentRunner.runAll(THREADS, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.stream().filter(o -> !o.value().replayed()).count()).isEqualTo(1);
        assertThat(balanceOf(from)).isEqualByComparingTo("90.00");
        assertThat(balanceOf(to)).isEqualByComparingTo("11.00");
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }

    @Test
    void fundingAndTransfersRunningTogetherStayConsistent() throws Exception {
        AccountId a = fundedAccount("50.00");
        AccountId b = fundedAccount("50.00");
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            tasks.add(() -> funding.fund(Callers.ADMIN, UUID.randomUUID(), a, Money.eur("1.00")));
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), a, b, Money.eur("1.00")));
            tasks.add(() -> TestLedger.transfer(transfers, jdbc, UUID.randomUUID(), b, a, Money.eur("1.00")));
        }
        Collections.shuffle(tasks, new Random(11));

        List<Outcome<Object>> outcomes = ConcurrentRunner.runAll(THREADS, tasks);

        assertOnlyExpectedErrors(outcomes);
        LedgerAssertions.assertLedgerConsistent(jdbc);
    }
}
