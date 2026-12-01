package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.PostingResult;
import com.nextbank.account.application.ReferenceConflictException;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.InvalidAccountStateException;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class LedgerIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");

    @Autowired AccountLifecycleService lifecycle;
    @Autowired FundingService funding;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    private AccountId newAccount() {
        return lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), EUR).id();
    }

    private BigDecimal balanceOf(AccountId id) {
        return jdbc.queryForObject("select balance from account where id = ?", BigDecimal.class, id.value());
    }

    private int journalCount(UUID reference) {
        return jdbc.queryForObject("select count(*) from journal_transaction where reference = ?", Integer.class, reference);
    }

    @Test
    void fundingWritesTwoBalancedEntriesAndMovesBothBalances() {
        AccountId id = newAccount();
        BigDecimal fundingBefore = jdbc.queryForObject("select balance from account where kind = 'FUNDING'", BigDecimal.class);
        UUID ref = UUID.randomUUID();

        PostingResult result = funding.fund(Callers.ADMIN, ref, id, Money.eur("100.00"));

        assertThat(result.replayed()).isFalse();
        assertThat(balanceOf(id)).isEqualByComparingTo("100.00");
        assertThat(jdbc.queryForObject("select balance from account where kind = 'FUNDING'", BigDecimal.class))
                .isEqualByComparingTo(fundingBefore.subtract(new BigDecimal("100.00")));
        List<BigDecimal> amounts = jdbc.queryForList(
                "select e.amount from ledger_entry e join journal_transaction j on j.id = e.transaction_id "
                        + "where j.reference = ? order by e.amount", BigDecimal.class, ref);
        assertThat(amounts).hasSize(2);
        assertThat(amounts.get(0).add(amounts.get(1))).isEqualByComparingTo("0");
    }

    @Test
    void duplicateReferenceReplaysWithoutCreatingMoneyTwice() {
        AccountId id = newAccount();
        UUID ref = UUID.randomUUID();
        PostingResult first = funding.fund(Callers.ADMIN, ref, id, Money.eur("50.00"));
        PostingResult second = funding.fund(Callers.ADMIN, ref, id, Money.eur("50.00"));

        assertThat(second.replayed()).isTrue();
        assertThat(second.transaction().id()).isEqualTo(first.transaction().id());
        assertThat(balanceOf(id)).isEqualByComparingTo("50.00");
        assertThat(journalCount(ref)).isEqualTo(1);
    }

    @Test
    void reusingAReferenceForDifferentContentIsAConflict() {
        AccountId id = newAccount();
        UUID ref = UUID.randomUUID();
        funding.fund(Callers.ADMIN, ref, id, Money.eur("50.00"));
        assertThatThrownBy(() -> funding.fund(Callers.ADMIN, ref, id, Money.eur("60.00"))).isInstanceOf(ReferenceConflictException.class);
        assertThatThrownBy(() -> funding.fund(Callers.ADMIN, ref, newAccount(), Money.eur("50.00"))).isInstanceOf(ReferenceConflictException.class);
        assertThat(balanceOf(id)).isEqualByComparingTo("50.00");
    }

    @Test
    void concurrentDuplicateRequestsProduceExactlyOneTransaction() throws Exception {
        AccountId id = newAccount();
        UUID ref = UUID.randomUUID();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PostingResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<PostingResult> task = () -> {
                start.await();
                return funding.fund(Callers.ADMIN, ref, id, Money.eur("25.00"));
            };
            futures.add(pool.submit(task));
        }
        start.countDown();
        long created = 0;
        for (Future<PostingResult> f : futures) {
            if (!f.get().replayed()) {
                created++;
            }
        }
        pool.shutdown();

        assertThat(created).isEqualTo(1);
        assertThat(journalCount(ref)).isEqualTo(1);
        assertThat(balanceOf(id)).isEqualByComparingTo("25.00");
    }

    @Test
    void rejectsNonPositiveAmounts() {
        AccountId id = newAccount();
        assertThatThrownBy(() -> funding.fund(Callers.ADMIN, UUID.randomUUID(), id, Money.eur("0"))).isInstanceOf(NonPositiveAmountException.class);
        assertThatThrownBy(() -> funding.fund(Callers.ADMIN, UUID.randomUUID(), id, Money.eur("-1.00"))).isInstanceOf(NonPositiveAmountException.class);
    }

    @Test
    void failedFundingLeavesNoTraceBecauseTheWholeTransactionRollsBack() {
        AccountId id = newAccount();
        lifecycle.freeze(Callers.ADMIN, id);
        UUID ref = UUID.randomUUID();
        BigDecimal fundingBefore = jdbc.queryForObject("select balance from account where kind = 'FUNDING'", BigDecimal.class);

        assertThatThrownBy(() -> funding.fund(Callers.ADMIN, ref, id, Money.eur("10.00"))).isInstanceOf(InvalidAccountStateException.class);

        assertThat(journalCount(ref)).isZero();
        assertThat(jdbc.queryForObject("select balance from account where kind = 'FUNDING'", BigDecimal.class))
                .isEqualByComparingTo(fundingBefore);
    }

    @Test
    void databaseRefusesToUpdateDeleteOrTruncateTheLedger() {
        AccountId id = newAccount();
        funding.fund(Callers.ADMIN, UUID.randomUUID(), id, Money.eur("5.00"));
        assertThatThrownBy(() -> jdbc.update("update ledger_entry set amount = amount + 1 where account_id = ?", id.value()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from ledger_entry where account_id = ?", id.value()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("update journal_transaction set type = 'X'"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("truncate ledger_entry"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThat(balanceOf(id)).isEqualByComparingTo("5.00");
    }

    @Test
    void databaseRefusesAnUnbalancedJournalAtCommit() {
        AccountId id = newAccount();
        UUID journalId = UUID.randomUUID();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            Timestamp now = Timestamp.from(Instant.now());
            jdbc.update("insert into journal_transaction values (?, ?, 'FUNDING', 'EUR', ?)", journalId, UUID.randomUUID(), now);
            jdbc.update("insert into ledger_entry values (?, ?, ?, 10.00, ?)", UUID.randomUUID(), journalId, id.value(), now);
        })).isInstanceOf(DataAccessException.class).hasMessageContaining("unbalanced");
        assertThat(jdbc.queryForObject("select count(*) from journal_transaction where id = ?", Integer.class, journalId)).isZero();
    }

    @Test
    void databaseRefusesANegativeCustomerBalance() {
        AccountId id = newAccount();
        assertThatThrownBy(() -> jdbc.update("update account set balance = -0.01 where id = ?", id.value()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("account_no_overdraft");
    }

    @Test
    void ledgerAlwaysReconcilesWithBalancesAndSumsToZero() {
        funding.fund(Callers.ADMIN, UUID.randomUUID(), newAccount(), Money.eur("12.34"));
        assertThat(jdbc.queryForObject("select coalesce(sum(amount), 0) from ledger_entry", BigDecimal.class)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select coalesce(sum(balance), 0) from account", BigDecimal.class)).isEqualByComparingTo("0");
        Integer drifted = jdbc.queryForObject(
                "select count(*) from account a where a.balance <> coalesce((select sum(e.amount) from ledger_entry e where e.account_id = a.id), 0)",
                Integer.class);
        assertThat(drifted).isZero();
    }
}
