package com.nextbank.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.transfer.ConcurrentRunner.Outcome;
import com.nextbank.transfer.application.ClaimedTransfer;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** The repository is a durable, multi-replica-safe work queue; these tests prove it with a real database. */
class JdbcTransferRepositoryIntegrationTest extends AbstractIntegrationTest {

    static final Instant T0 = Instant.parse("2026-06-01T10:00:00Z");
    static final Duration LEASE = Duration.ofSeconds(30);
    static final UUID INITIATOR = UUID.randomUUID();

    private Transfer transfer(UUID key) {
        return Transfer.accept(UUID.randomUUID(), key, INITIATOR, UUID.randomUUID(), UUID.randomUUID(), Money.eur("10.00"), T0);
    }

    private Transfer insertDue(Instant dueAt) {
        Transfer t = transfer(UUID.randomUUID());
        assertThat(repository.insertIfAbsent(t, dueAt, null)).isTrue();
        return t;
    }

    @Test
    void insertsOnceAndReadsBackEveryField() {
        Transfer t = transfer(UUID.randomUUID());
        assertThat(repository.insertIfAbsent(t, T0, "trace-1")).isTrue();

        Transfer loaded = repository.findById(t.id()).orElseThrow();
        assertThat(loaded.status()).isEqualTo(TransferStatus.PENDING);
        assertThat(loaded.idempotencyKey()).isEqualTo(t.idempotencyKey());
        assertThat(loaded.fromAccountId()).isEqualTo(t.fromAccountId());
        assertThat(loaded.toAccountId()).isEqualTo(t.toAccountId());
        assertThat(loaded.amount()).isEqualTo(Money.eur("10.00"));
        assertThat(loaded.fingerprint()).isEqualTo(t.fingerprint());
        assertThat(loaded.createdAt()).isEqualTo(T0);
        assertThat(repository.findByIdempotencyKey(INITIATOR, t.idempotencyKey())).get().extracting(Transfer::id).isEqualTo(t.id());
    }

    @Test
    void theSameIdempotencyKeyIsNeverInsertedTwice() {
        UUID key = UUID.randomUUID();
        assertThat(repository.insertIfAbsent(transfer(key), T0, null)).isTrue();
        assertThat(repository.insertIfAbsent(transfer(key), T0, null)).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isEqualTo(1);
    }

    @Test
    void concurrentDuplicatesProduceExactlyOneRowAndNoExceptions() throws Exception {
        UUID key = UUID.randomUUID();
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            tasks.add(() -> repository.insertIfAbsent(transfer(key), T0, null));
        }
        List<Outcome<Boolean>> outcomes = ConcurrentRunner.runAll(16, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.stream().filter(o -> o.value()).count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isEqualTo(1);
    }

    @Test
    void claimsOnlyDueWorkAndLeasesIt() {
        Transfer a = insertDue(T0);
        Transfer b = insertDue(T0.plusSeconds(1));
        insertDue(T0.plusSeconds(3600)); // not due yet

        List<ClaimedTransfer> claimed = repository.claimDue(10, T0.plusSeconds(5), LEASE);

        assertThat(claimed).extracting(c -> c.transfer().id()).containsExactlyInAnyOrder(a.id(), b.id());
        assertThat(claimed).allSatisfy(c -> assertThat(c.attempts()).isEqualTo(1));
        assertThat(claimed.stream().map(ClaimedTransfer::token).distinct()).hasSize(2);
        assertThat(repository.claimDue(10, T0.plusSeconds(6), LEASE)).as("still leased").isEmpty();
    }

    @Test
    void claimsOldestDueFirstAndHonoursTheBatchLimit() {
        Transfer newer = insertDue(T0.plusSeconds(2));
        Transfer oldest = insertDue(T0);
        Transfer middle = insertDue(T0.plusSeconds(1));

        List<ClaimedTransfer> first = repository.claimDue(2, T0.plusSeconds(10), LEASE);
        assertThat(first).extracting(c -> c.transfer().id()).containsExactlyInAnyOrder(oldest.id(), middle.id());
        assertThat(repository.claimDue(2, T0.plusSeconds(10), LEASE)).extracting(c -> c.transfer().id())
                .containsExactly(newer.id());
    }

    @Test
    void anExpiredLeaseLetsAnotherWorkerTakeOver() {
        Transfer t = insertDue(T0);
        ClaimedTransfer first = repository.claimDue(1, T0, LEASE).getFirst();

        assertThat(repository.claimDue(1, T0.plusSeconds(29), LEASE)).isEmpty();
        ClaimedTransfer second = repository.claimDue(1, T0.plusSeconds(31), LEASE).getFirst();

        assertThat(second.transfer().id()).isEqualTo(t.id());
        assertThat(second.attempts()).isEqualTo(2);
        assertThat(second.token()).isNotEqualTo(first.token());
    }

    @Test
    void aStaleLeaseHolderCannotRecordAnOutcome() {
        Transfer t = insertDue(T0);
        ClaimedTransfer slow = repository.claimDue(1, T0, LEASE).getFirst();
        ClaimedTransfer takeover = repository.claimDue(1, T0.plusSeconds(31), LEASE).getFirst();
        UUID ledgerTx = UUID.randomUUID();

        assertThat(repository.recordFailed(t.id(), slow.token(), FailureCode.INSUFFICIENT_FUNDS, T0.plusSeconds(32)))
                .as("a worker that lost its lease must not decide the outcome").isFalse();
        assertThat(repository.recordCompleted(t.id(), slow.token(), ledgerTx, T0.plusSeconds(32))).isFalse();
        assertThat(repository.findById(t.id()).orElseThrow().status()).isEqualTo(TransferStatus.PENDING);

        assertThat(repository.recordCompleted(t.id(), takeover.token(), ledgerTx, T0.plusSeconds(33))).isTrue();
        Transfer done = repository.findById(t.id()).orElseThrow();
        assertThat(done.status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(done.ledgerTransactionId()).isEqualTo(ledgerTx);
    }

    @Test
    void aTerminalTransferIsNeverChangedAgain() {
        Transfer t = insertDue(T0);
        ClaimedTransfer c = repository.claimDue(1, T0, LEASE).getFirst();
        assertThat(repository.recordFailed(t.id(), c.token(), FailureCode.ACCOUNT_NOT_FOUND, T0)).isTrue();

        assertThat(repository.recordFailed(t.id(), c.token(), FailureCode.REJECTED_BY_LEDGER, T0)).isFalse();
        assertThat(repository.recordCompleted(t.id(), c.token(), UUID.randomUUID(), T0)).isFalse();
        assertThat(repository.reschedule(t.id(), c.token(), T0.plusSeconds(60), T0)).isFalse();
        Transfer loaded = repository.findById(t.id()).orElseThrow();
        assertThat(loaded.status()).isEqualTo(TransferStatus.FAILED);
        assertThat(loaded.failureCode()).isEqualTo(FailureCode.ACCOUNT_NOT_FOUND);
        assertThat(repository.claimDue(10, T0.plusSeconds(3600), LEASE)).isEmpty();
    }

    @Test
    void rescheduledWorkWaitsUntilItsNextAttempt() {
        Transfer t = insertDue(T0);
        ClaimedTransfer c = repository.claimDue(1, T0, LEASE).getFirst();
        assertThat(repository.reschedule(t.id(), c.token(), T0.plusSeconds(100), T0)).isTrue();

        assertThat(repository.claimDue(1, T0.plusSeconds(99), LEASE)).isEmpty();
        ClaimedTransfer again = repository.claimDue(1, T0.plusSeconds(100), LEASE).getFirst();
        assertThat(again.attempts()).isEqualTo(2);
    }

    @Test
    void concurrentClaimersNeverReceiveTheSameTransfer() throws Exception {
        for (int i = 0; i < 60; i++) {
            insertDue(T0);
        }
        List<Callable<List<ClaimedTransfer>>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                List<ClaimedTransfer> mine = new ArrayList<>();
                List<ClaimedTransfer> batch;
                while (!(batch = repository.claimDue(5, T0.plusSeconds(1), LEASE)).isEmpty()) {
                    mine.addAll(batch);
                }
                return mine;
            });
        }
        List<Outcome<List<ClaimedTransfer>>> outcomes = ConcurrentRunner.runAll(8, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        Set<UUID> seen = new HashSet<>();
        int total = 0;
        for (var o : outcomes) {
            for (ClaimedTransfer c : o.value()) {
                total++;
                assertThat(seen.add(c.transfer().id())).as("claimed twice: " + c.transfer().id()).isTrue();
            }
        }
        assertThat(total).isEqualTo(60);
    }

    @Test
    void theDatabaseItselfRefusesInconsistentRows() {
        Transfer t = insertDue(T0);
        assertThatThrownBy(() -> jdbc.update("update transfer set status = 'COMPLETED' where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update transfer set status = 'FAILED' where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update transfer set amount = 0 where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update transfer set to_account_id = from_account_id where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update transfer set status = 'LOST' where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
