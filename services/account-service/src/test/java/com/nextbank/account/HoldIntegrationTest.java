package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.ConcurrentRunner.Outcome;
import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.FundingService;
import com.nextbank.account.application.HoldExpiredException;
import com.nextbank.account.application.HoldNotActiveException;
import com.nextbank.account.application.HoldNotFoundException;
import com.nextbank.account.application.HoldService;
import com.nextbank.account.application.ReferenceConflictException;
import com.nextbank.account.application.TransferService;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.NotAccountOwnerException;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.HoldStatus;
import com.nextbank.account.domain.InsufficientFundsException;
import com.nextbank.account.domain.InvalidAccountStateException;
import com.nextbank.account.domain.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Fund holds against a real PostgreSQL: the money invariants, idempotency and races (ADR-0013). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class HoldIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");

    @Autowired AccountLifecycleService lifecycle;
    @Autowired FundingService funding;
    @Autowired TransferService transfers;
    @Autowired HoldService holds;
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

    private BigDecimal column(AccountId id, String column) {
        return jdbc.queryForObject("select " + column + " from account where id = ?", BigDecimal.class, id.value());
    }

    private void assertConsistent() {
        LedgerAssertions.assertLedgerConsistent(jdbc);
        assertThat(jdbc.queryForObject("select count(*) from account a where a.reserved <> coalesce("
                + "(select sum(h.amount) from fund_hold h where h.account_id = a.id and h.status = 'HELD'), 0)",
                Integer.class)).as("accounts whose reserved differs from the sum of their HELD holds").isZero();
    }

    // ------------------------------------------------------------------ reserve

    @Test
    void reservingSetsMoneyAsideWithoutTouchingTheLedger() {
        Owned a = account("100.00"), b = account("0");
        int entriesBefore = jdbc.queryForObject("select count(*) from ledger_entry", Integer.class);
        UUID t = UUID.randomUUID();

        var result = holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());

        assertThat(result.replayed()).isFalse();
        assertThat(result.hold().status()).isEqualTo(HoldStatus.HELD);
        assertThat(column(a.id(), "balance")).isEqualByComparingTo("100.00");
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("60.00");
        assertThat(column(b.id(), "balance")).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select count(*) from ledger_entry", Integer.class)).isEqualTo(entriesBefore);
        assertConsistent();
    }

    @Test
    void reservingIsIdempotentAndAMismatchedRepeatIsAConflict() {
        Owned a = account("100.00"), b = account("0"), c = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("40.00"), a.owner());

        var again = holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("40.00"), a.owner());

        assertThat(again.replayed()).isTrue();
        assertThat(column(a.id(), "reserved")).as("not reserved twice").isEqualByComparingTo("40.00");
        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("41.00"), a.owner()))
                .isInstanceOf(ReferenceConflictException.class);
        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, t, a.id(), c.id(), Money.eur("40.00"), a.owner()))
                .isInstanceOf(ReferenceConflictException.class);
        assertConsistent();
    }

    @Test
    void youCannotReserveMoreThanIsAvailableAndAHoldReducesWhatIsAvailable() {
        Owned a = account("100.00"), b = account("0");
        holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("70.00"), a.owner());

        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("30.01"), a.owner()))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(jdbc.queryForObject("select count(*) from fund_hold where account_id = ?", Integer.class, a.id().value()))
                .as("a refused reservation leaves no trace").isEqualTo(1);
        holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("30.00"), a.owner());
        assertConsistent();
    }

    @Test
    void aDirectTransferCannotSpendHeldMoney() {
        Owned a = account("100.00"), b = account("0");
        holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("80.00"), a.owner());

        assertThatThrownBy(() -> transfers.transfer(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("20.01"), a.owner()))
                .isInstanceOf(InsufficientFundsException.class);
        transfers.transfer(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("20.00"), a.owner());
        assertThat(column(a.id(), "balance")).isEqualByComparingTo("80.00");
        assertConsistent();
    }

    @Test
    void onlyTheOwnerOfTheSourceMayReserveAndOnlyAServiceMayCall() {
        Owned a = account("100.00"), b = account("0");
        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("1.00"), b.owner()))
                .isInstanceOf(NotAccountOwnerException.class);
        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, UUID.randomUUID(), AccountId.newId(), b.id(), Money.eur("1.00"), a.owner()))
                .isInstanceOf(NotAccountOwnerException.class);
        for (var caller : List.of(Callers.customer(a.owner()), Callers.ADMIN)) {
            assertThatThrownBy(() -> holds.reserve(caller, UUID.randomUUID(), a.id(), b.id(), Money.eur("1.00"), a.owner()))
                    .isInstanceOf(ForbiddenException.class);
        }
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("0");
    }

    @Test
    void aFrozenSourceCannotReserve() {
        Owned a = account("100.00"), b = account("0");
        lifecycle.freeze(Callers.ADMIN, a.id());
        assertThatThrownBy(() -> holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("1.00"), a.owner()))
                .isInstanceOf(InvalidAccountStateException.class);
    }

    // ------------------------------------------------------------------ settle

    @Test
    void settlingMovesTheMoneyOnceAndKeepsTheLedgerBalanced() {
        Owned a = account("100.00"), b = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());

        var settled = holds.settle(Callers.LEDGER, t);

        assertThat(settled.hold().status()).isEqualTo(HoldStatus.SETTLED);
        assertThat(column(a.id(), "balance")).isEqualByComparingTo("40.00");
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("0");
        assertThat(column(b.id(), "balance")).isEqualByComparingTo("60.00");
        assertThat(jdbc.queryForObject("select count(*) from journal_transaction where reference = ?", Integer.class, t)).isEqualTo(1);
        assertConsistent();
    }

    @Test
    void settlingTwiceIsAReplayThatMovesNothingMore() {
        Owned a = account("100.00"), b = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());
        holds.settle(Callers.LEDGER, t);

        assertThat(holds.settle(Callers.LEDGER, t).replayed()).isTrue();

        assertThat(column(b.id(), "balance")).isEqualByComparingTo("60.00");
        assertConsistent();
    }

    @Test
    void ifTheDestinationCannotReceiveTheSettlementFailsAndTheHoldSurvivesForRelease() {
        Owned a = account("100.00"), b = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());
        lifecycle.freeze(Callers.ADMIN, b.id());

        assertThatThrownBy(() -> holds.settle(Callers.LEDGER, t)).isInstanceOf(InvalidAccountStateException.class);

        assertThat(holds.get(Callers.LEDGER, t).hold().status()).isEqualTo(HoldStatus.HELD);
        assertThat(column(a.id(), "reserved")).as("nothing half-done").isEqualByComparingTo("60.00");
        assertThat(column(a.id(), "balance")).isEqualByComparingTo("100.00");
        holds.release(Callers.LEDGER, t);
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("0");
        assertConsistent();
    }

    @Test
    void anUnknownHoldIsNotFound() {
        assertThatThrownBy(() -> holds.settle(Callers.LEDGER, UUID.randomUUID())).isInstanceOf(HoldNotFoundException.class);
        assertThatThrownBy(() -> holds.release(Callers.LEDGER, UUID.randomUUID())).isInstanceOf(HoldNotFoundException.class);
    }

    // ------------------------------------------------------------------ release

    @Test
    void releasingGivesTheMoneyBackAndWritesNothingToTheLedger() {
        Owned a = account("100.00"), b = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());
        int entriesBefore = jdbc.queryForObject("select count(*) from ledger_entry", Integer.class);

        assertThat(holds.release(Callers.LEDGER, t).hold().status()).isEqualTo(HoldStatus.RELEASED);
        assertThat(holds.release(Callers.LEDGER, t).replayed()).as("idempotent").isTrue();

        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select count(*) from ledger_entry", Integer.class)).isEqualTo(entriesBefore);
        transfers.transfer(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("100.00"), a.owner()); // all spendable again
        assertConsistent();
    }

    @Test
    void aResolvedHoldCannotBeResolvedTheOtherWay() {
        Owned a = account("100.00"), b = account("0");
        UUID settled = UUID.randomUUID(), released = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, settled, a.id(), b.id(), Money.eur("10.00"), a.owner());
        holds.reserve(Callers.LEDGER, released, a.id(), b.id(), Money.eur("10.00"), a.owner());
        holds.settle(Callers.LEDGER, settled);
        holds.release(Callers.LEDGER, released);

        assertThatThrownBy(() -> holds.release(Callers.LEDGER, settled)).isInstanceOf(HoldNotActiveException.class);
        assertThatThrownBy(() -> holds.settle(Callers.LEDGER, released)).isInstanceOf(HoldNotActiveException.class);
        assertConsistent();
    }

    // ------------------------------------------------------------------ expiry

    private void expire(UUID transfer) {
        jdbc.update("update fund_hold set expires_at = now() - interval '1 second', created_at = now() - interval '1 hour' "
                + "where transfer_id = ?", transfer);
    }

    @Test
    void anExpiredHoldCannotBeSettledAndTheJanitorGivesTheMoneyBack() {
        Owned a = account("100.00"), b = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());
        expire(t);

        assertThatThrownBy(() -> holds.settle(Callers.LEDGER, t)).isInstanceOf(HoldExpiredException.class);
        assertThat(holds.findExpired(50)).contains(t);
        assertThat(holds.releaseIfExpired(t)).isTrue();

        assertThat(holds.get(Callers.LEDGER, t).hold().status()).isEqualTo(HoldStatus.RELEASED);
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("0");
        assertThat(holds.releaseIfExpired(t)).as("second run is a no-op").isFalse();
        assertConsistent();
    }

    @Test
    void theJanitorLeavesLiveAndSettledHoldsAlone() {
        Owned a = account("100.00"), b = account("0");
        UUID live = UUID.randomUUID(), done = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, live, a.id(), b.id(), Money.eur("10.00"), a.owner());
        holds.reserve(Callers.LEDGER, done, a.id(), b.id(), Money.eur("10.00"), a.owner());
        holds.settle(Callers.LEDGER, done);

        assertThat(holds.releaseIfExpired(live)).isFalse();
        assertThat(holds.releaseIfExpired(done)).isFalse();
        assertThat(holds.get(Callers.LEDGER, live).hold().status()).isEqualTo(HoldStatus.HELD);
        assertThat(holds.get(Callers.LEDGER, done).hold().status()).isEqualTo(HoldStatus.SETTLED);
        assertConsistent();
    }

    // ------------------------------------------------------------------ database defence in depth

    @Test
    void theDatabaseItselfRefusesReservedFundsAboveTheBalance() {
        Owned a = account("10.00");
        assertThatThrownBy(() -> jdbc.update("update account set reserved = 10.01 where id = ?", a.id().value()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update account set reserved = -1 where id = ?", a.id().value()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ------------------------------------------------------------------ races

    @RepeatedTest(5)
    void concurrentReservationsNeverReserveMoreThanTheBalance() throws Exception {
        Owned a = account("100.00"), b = account("0");
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            tasks.add(() -> {
                try {
                    holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("30.00"), a.owner());
                    return true;
                } catch (InsufficientFundsException e) {
                    return false;
                }
            });
        }
        var results = ConcurrentRunner.runAll(12, tasks);
        assertThat(results).allMatch(Outcome::ok);
        assertThat(results.stream().filter(Outcome::value).count()).as("100.00 fits three holds of 30.00").isEqualTo(3);
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("90.00");
        assertConsistent();
    }

    @RepeatedTest(5)
    void holdsAndDirectTransfersRacingForTheSameMoneyNeverOverspend() throws Exception {
        Owned a = account("100.00"), b = account("0");
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> attempt(() -> holds.reserve(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("30.00"), a.owner())));
            tasks.add(() -> attempt(() -> transfers.transfer(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("30.00"), a.owner())));
        }
        var results = ConcurrentRunner.runAll(12, tasks);
        assertThat(results).allMatch(Outcome::ok);
        assertThat(results.stream().filter(Outcome::value).count()).as("three of 30.00 fit in 100.00").isEqualTo(3);
        BigDecimal spent = new BigDecimal("100.00").subtract(column(a.id(), "balance"));
        assertThat(spent.add(column(a.id(), "reserved"))).as("spent + held").isEqualByComparingTo("90.00");
        assertConsistent();
    }

    @RepeatedTest(5)
    void settleAndReleaseRacingOnOneHoldHaveExactlyOneWinner() throws Exception {
        Owned a = account("100.00"), b = account("0");
        UUID t = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t, a.id(), b.id(), Money.eur("60.00"), a.owner());
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> outcome(() -> holds.settle(Callers.LEDGER, t), "settle"));
            tasks.add(() -> outcome(() -> holds.release(Callers.LEDGER, t), "release"));
        }
        var results = ConcurrentRunner.runAll(8, tasks);
        assertThat(results).allMatch(Outcome::ok);
        HoldStatus end = holds.get(Callers.LEDGER, t).hold().status();
        assertThat(end).isIn(HoldStatus.SETTLED, HoldStatus.RELEASED);
        assertThat(column(b.id(), "balance")).isEqualByComparingTo(end == HoldStatus.SETTLED ? "60.00" : "0");
        assertThat(column(a.id(), "reserved")).isEqualByComparingTo("0");
        assertConsistent();
    }

    @RepeatedTest(5)
    void opposingSettlementsAndTransfersDoNotDeadlock() throws Exception {
        Owned a = account("100.00"), b = account("100.00");
        UUID t1 = UUID.randomUUID(), t2 = UUID.randomUUID();
        holds.reserve(Callers.LEDGER, t1, a.id(), b.id(), Money.eur("10.00"), a.owner());
        holds.reserve(Callers.LEDGER, t2, b.id(), a.id(), Money.eur("10.00"), b.owner());
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> attempt(() -> holds.settle(Callers.LEDGER, t1)));
            tasks.add(() -> attempt(() -> holds.settle(Callers.LEDGER, t2)));
            tasks.add(() -> attempt(() -> transfers.transfer(Callers.LEDGER, UUID.randomUUID(), a.id(), b.id(), Money.eur("1.00"), a.owner())));
            tasks.add(() -> attempt(() -> transfers.transfer(Callers.LEDGER, UUID.randomUUID(), b.id(), a.id(), Money.eur("1.00"), b.owner())));
        }
        var results = ConcurrentRunner.runAll(16, tasks);
        assertThat(results).as("no deadlock or unexpected error").allMatch(Outcome::ok);
        assertThat(holds.get(Callers.LEDGER, t1).hold().status()).isEqualTo(HoldStatus.SETTLED);
        assertThat(holds.get(Callers.LEDGER, t2).hold().status()).isEqualTo(HoldStatus.SETTLED);
        assertConsistent();
    }

    private static boolean attempt(Runnable r) {
        try {
            r.run();
            return true;
        } catch (InsufficientFundsException e) {
            return false;
        }
    }

    private static String outcome(Runnable r, String name) {
        try {
            r.run();
            return name;
        } catch (HoldNotActiveException e) {
            return name + "-refused";
        }
    }
}
