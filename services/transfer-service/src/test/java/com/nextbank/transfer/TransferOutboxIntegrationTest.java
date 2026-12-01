package com.nextbank.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.nextbank.transfer.application.TransferCommand;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;

/** The outcome and its event are one transaction. */
class TransferOutboxIntegrationTest extends AbstractIntegrationTest {


    private Transfer initiate() {
        return initiation.initiate(Callers.anyCustomer(), UUID.randomUUID(),
                new TransferCommand(UUID.randomUUID(), UUID.randomUUID(), Money.eur("25.00"), "trace-ob")).transfer();
    }

    private List<java.util.Map<String, Object>> outbox() {
        return jdbc.queryForList("select * from outbox_event order by created_at");
    }

    @Test
    void aCompletedTransferStoresExactlyOneTransferCompletedEvent() {
        Transfer t = initiate();
        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);

        processor.processDue();

        var rows = outbox();
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("event_type")).isEqualTo("TransferCompleted");
        assertThat(rows.getFirst().get("aggregate_id")).isEqualTo(t.id());
        assertThat(rows.getFirst().get("correlation_id")).isEqualTo("trace-ob");
        assertThat((String) rows.getFirst().get("payload")).contains(ledgerTx.toString());
        assertThat(rows.getFirst().get("published_at")).isNull();
    }

    @Test
    void aFailedTransferStoresATransferFailedEventWithTheReason() {
        initiate();
        LedgerStub.refuses(422, "insufficient-funds");

        processor.processDue();

        var rows = outbox();
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("event_type")).isEqualTo("TransferFailed");
        assertThat((String) rows.getFirst().get("payload")).contains("INSUFFICIENT_FUNDS");
    }

    @Test
    void anUnknownOutcomeAnnouncesNothing() {
        initiate();
        LedgerStub.failsWith(503);
        processor.processDue();
        assertThat(outbox()).isEmpty();
    }

    @Test
    void ifTheEventCannotBeStoredTheOutcomeIsNotRecordedEitherAndItRecoversLater() {
        Transfer t = initiate();
        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);
        // make the event insert fail for real: a CHECK that no row can satisfy (NOT VALID: existing rows are ignored)
        jdbc.execute("alter table outbox_event add constraint reject_everything check (false) not valid");
        try {
            processor.processDue();
            assertThat(repository.findById(t.id()).orElseThrow().status())
                    .as("the outcome was rolled back together with the failed event").isEqualTo(TransferStatus.PENDING);
            assertThat(outbox()).isEmpty();
        } finally {
            jdbc.execute("alter table outbox_event drop constraint reject_everything");
        }

        // once the database works again the lease expires and the very same transfer is finished and announced
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            processor.processDue();
            return repository.findById(t.id()).orElseThrow().status() == TransferStatus.COMPLETED;
        });
        assertThat(outbox()).hasSize(1);
    }

    @Test
    void racingProcessorsStoreOneEventPerTransfer() throws Exception {
        for (int i = 0; i < 30; i++) {
            initiate();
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
        ConcurrentRunner.runAll(8, tasks);

        assertThat(outbox()).hasSize(30);
        assertThat(jdbc.queryForObject("select count(distinct aggregate_id) from outbox_event", Integer.class)).isEqualTo(30);
    }
}
