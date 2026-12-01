package com.nextbank.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.nextbank.transfer.ConcurrentRunner.Outcome;
import com.nextbank.transfer.application.ClaimedTransfer;
import com.nextbank.transfer.application.TransferCommand;
import com.nextbank.transfer.application.port.LedgerClient;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The failure scenarios of the brief: timeouts, unavailable ledger, crash between commit and record. */
class TransferProcessorIntegrationTest extends AbstractIntegrationTest {

    @Autowired LedgerClient ledgerClient;

    private Transfer initiate() {
        return initiation.initiate(Callers.anyCustomer(), UUID.randomUUID(),
                new TransferCommand(UUID.randomUUID(), UUID.randomUUID(), Money.eur("25.00"), "trace-it")).transfer();
    }

    private Transfer reload(Transfer t) {
        return repository.findById(t.id()).orElseThrow();
    }

    private int attempts(Transfer t) {
        return jdbc.queryForObject("select attempts from transfer where id = ?", Integer.class, t.id());
    }

    @Test
    void aSuccessfulLedgerCallCompletesTheTransfer() {
        Transfer t = initiate();
        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);

        assertThat(processor.processDue()).isEqualTo(1);

        Transfer done = reload(t);
        assertThat(done.status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(done.ledgerTransactionId()).isEqualTo(ledgerTx);
        assertThat(processor.processDue()).as("nothing left to do").isZero();
    }

    @Test
    void aDefinitiveRefusalFailsTheTransferWithItsReason() {
        Transfer t = initiate();
        LedgerStub.refuses(422, "insufficient-funds");

        processor.processDue();

        Transfer failed = reload(t);
        assertThat(failed.status()).isEqualTo(TransferStatus.FAILED);
        assertThat(failed.failureCode()).isEqualTo(FailureCode.INSUFFICIENT_FUNDS);
        assertThat(failed.ledgerTransactionId()).isNull();
        assertThat(processor.processDue()).isZero();
        LedgerStub.SERVER.verify(1, postRequestedFor(urlEqualTo(LedgerStub.PATH)));
    }

    @Test
    void anUnavailableLedgerNeverFailsTheTransferItStaysPendingAndIsRetried() {
        Transfer t = initiate();
        LedgerStub.failsWith(503);

        for (int round = 1; round <= 3; round++) {
            int r = round;
            await().atMost(Duration.ofSeconds(5)).until(() -> processor.processDue() == 1);
            assertThat(reload(t).status()).isEqualTo(TransferStatus.PENDING);
            assertThat(attempts(t)).isEqualTo(r);
        }

        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            processor.processDue();
            return reload(t).status() == TransferStatus.COMPLETED;
        });
        assertThat(reload(t).ledgerTransactionId()).isEqualTo(ledgerTx);
    }

    @Test
    void aSlowLedgerTimesOutAndTheTransferIsRetriedNotLost() {
        Transfer t = initiate();
        LedgerStub.SERVER.stubFor(WireMock.post(urlEqualTo(LedgerStub.PATH)).willReturn(
                WireMock.aResponse().withStatus(201).withFixedDelay(3_000)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"transactionId\":\"" + UUID.randomUUID() + "\"}")));

        long start = System.nanoTime();
        processor.processDue();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).as("read-timeout is 1s").isLessThan(Duration.ofMillis(2_500));
        assertThat(reload(t).status()).isEqualTo(TransferStatus.PENDING);
    }

    /**
     * THE crash window of ADR-0004: the ledger committed, but this service died before recording the result.
     * Nothing was lost and nothing is duplicated: the lease expires, the transfer is claimed again, and the
     * idempotent ledger command returns the original transaction.
     */
    @Test
    void recoversAfterACrashBetweenTheLedgerCommitAndRecordingTheOutcome() {
        Transfer t = initiate();
        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);

        // worker A claims, the ledger commits... and A "crashes": no outcome is ever recorded
        ClaimedTransfer workerA = repository.claimDue(1, Instant.now(), Duration.ofMillis(300)).getFirst();
        assertThat(ledgerClient.execute(workerA.transfer())).isNotNull();
        assertThat(reload(t).status()).isEqualTo(TransferStatus.PENDING);

        // the ledger answers a replay from now on (as the real one does for a known transferId)
        LedgerStub.replays(ledgerTx);
        await().atMost(Duration.ofSeconds(5)).until(() -> processor.processDue() == 1);

        Transfer recovered = reload(t);
        assertThat(recovered.status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(recovered.ledgerTransactionId()).isEqualTo(ledgerTx);
        assertThat(attempts(t)).isEqualTo(2);
        // both calls carried the SAME transfer id: that is what makes the second one a safe replay
        LedgerStub.SERVER.verify(2, postRequestedFor(urlEqualTo(LedgerStub.PATH))
                .withRequestBody(equalToJson("{\"transferId\":\"" + t.id() + "\"}", true, true)));
    }

    @Test
    void severalProcessorsRacingOnTheSameQueueExecuteEachTransferOnce() throws Exception {
        List<Transfer> transfers = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            transfers.add(initiate());
        }
        LedgerStub.executes(UUID.randomUUID());

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                int mine = 0, n;
                while ((n = processor.processDue()) > 0) {
                    mine += n;
                }
                return mine;
            });
        }
        List<Outcome<Integer>> outcomes = ConcurrentRunner.runAll(8, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(outcomes.stream().mapToInt(Outcome::value).sum()).isEqualTo(30);
        LedgerStub.SERVER.verify(30, postRequestedFor(urlEqualTo(LedgerStub.PATH)));
        assertThat(transfers).allSatisfy(t -> assertThat(reload(t).status()).isEqualTo(TransferStatus.COMPLETED));
    }

    @Test
    void theOriginatingCorrelationIdTravelsToTheLedgerEvenThoughProcessingIsAsynchronous() {
        initiate(); // created with correlation id "trace-it"
        LedgerStub.executes(UUID.randomUUID());

        processor.processDue();

        LedgerStub.SERVER.verify(postRequestedFor(urlEqualTo(LedgerStub.PATH))
                .withHeader("X-Correlation-Id", WireMock.equalTo("trace-it")));
    }
}
