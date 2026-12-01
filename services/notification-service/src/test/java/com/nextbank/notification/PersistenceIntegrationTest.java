package com.nextbank.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.notification.application.ClaimedNotification;
import com.nextbank.notification.application.EventProcessor;
import com.nextbank.notification.application.ProcessingResult;
import com.nextbank.notification.application.ReceivedEvent;
import com.nextbank.notification.application.port.AccountOwnerRepository;
import com.nextbank.notification.application.port.InboxRepository;
import com.nextbank.notification.application.port.NotificationRepository;
import com.nextbank.notification.domain.Notification;
import com.nextbank.notification.domain.NotificationKind;
import com.nextbank.notification.domain.RecipientUnknownException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class PersistenceIntegrationTest {

    static final Instant T0 = Instant.parse("2026-06-01T10:00:00Z");
    static final Duration LEASE = Duration.ofSeconds(30);

    @Autowired InboxRepository inbox;
    @Autowired AccountOwnerRepository owners;
    @Autowired com.nextbank.notification.application.port.ContactRepository contacts;
    @Autowired NotificationRepository notifications;
    @Autowired EventProcessor processor;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.execute("truncate table inbox, account_owner, customer_contact, notification");
    }

    private Notification notification(UUID event, UUID customer, NotificationKind kind) {
        return new Notification(UUID.randomUUID(), event, customer, kind, customer + "@customers.nextbank.test", "s", "b");
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    // ---- customer contacts -----------------------------------------------------------------------

    @Test
    void theNewestAddressWinsEvenWhenEventsArriveOutOfOrder() {
        UUID c = UUID.randomUUID();
        contacts.upsertIfNewer(c, "new@example.test", T0.plusSeconds(60), T0);
        contacts.upsertIfNewer(c, "old@example.test", T0, T0.plusSeconds(1));   // delivered late
        assertThat(contacts.findEmail(c)).contains("new@example.test");
        contacts.upsertIfNewer(c, "newest@example.test", T0.plusSeconds(120), T0.plusSeconds(2));
        assertThat(contacts.findEmail(c)).contains("newest@example.test");
        assertThat(contacts.findEmail(UUID.randomUUID())).isEmpty();
    }

    @Test
    void replayingTheSameAddressEventIsHarmless() {
        UUID c = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            contacts.upsertIfNewer(c, "same@example.test", T0, T0.plusSeconds(i));
        }
        assertThat(count("customer_contact")).isEqualTo(1);
        assertThat(contacts.findEmail(c)).contains("same@example.test");
    }

    // ---- inbox -----------------------------------------------------------------------------------

    @Test
    void anEventIsRecordedOnlyTheFirstTime() {
        UUID id = UUID.randomUUID();
        assertThat(inbox.recordIfNew(id, T0)).isTrue();
        assertThat(inbox.recordIfNew(id, T0)).isFalse();
        assertThat(count("inbox")).isEqualTo(1);
    }

    @Test
    void concurrentDeliveriesOfTheSameEventLetExactlyOneThrough() throws Exception {
        UUID id = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            Callable<Boolean> task = () -> {
                go.await();
                return inbox.recordIfNew(id, T0);
            };
            results.add(pool.submit(task));
        }
        go.countDown();
        int winners = 0;
        for (Future<Boolean> f : results) {
            winners += f.get() ? 1 : 0;
        }
        pool.shutdown();
        assertThat(winners).isEqualTo(1);
    }

    // ---- projection ------------------------------------------------------------------------------

    @Test
    void theOwnerProjectionIsUpsertedAndReadBack() {
        UUID account = UUID.randomUUID(), c1 = UUID.randomUUID(), c2 = UUID.randomUUID();
        assertThat(owners.findCustomer(account)).isEmpty();
        owners.upsert(account, c1, T0);
        owners.upsert(account, c1, T0); // replay of the same fact is harmless
        assertThat(owners.findCustomer(account)).contains(c1);
        owners.upsert(account, c2, T0);
        assertThat(owners.findCustomer(account)).contains(c2);
    }

    // ---- notification queue ----------------------------------------------------------------------

    @Test
    void theSameEventCustomerAndKindIsStoredOnce() {
        UUID event = UUID.randomUUID(), customer = UUID.randomUUID();
        assertThat(notifications.insertIfAbsent(notification(event, customer, NotificationKind.TRANSFER_SENT), T0)).isTrue();
        assertThat(notifications.insertIfAbsent(notification(event, customer, NotificationKind.TRANSFER_SENT), T0)).isFalse();
        assertThat(notifications.insertIfAbsent(notification(event, customer, NotificationKind.TRANSFER_RECEIVED), T0)).isTrue();
        assertThat(count("notification")).isEqualTo(2);
    }

    @Test
    void claimsAreLeasedAndAStaleHolderCannotRecordTheResult() {
        notifications.insertIfAbsent(notification(UUID.randomUUID(), UUID.randomUUID(), NotificationKind.TRANSFER_SENT), T0);
        ClaimedNotification slow = notifications.claimDue(5, T0, LEASE).getFirst();
        assertThat(notifications.claimDue(5, T0.plusSeconds(1), LEASE)).as("leased").isEmpty();
        ClaimedNotification current = notifications.claimDue(5, T0.plusSeconds(31), LEASE).getFirst();
        assertThat(current.attempts()).isEqualTo(2);

        UUID id = slow.notification().id();
        assertThat(notifications.markSent(id, slow.token(), T0.plusSeconds(32))).isFalse();
        assertThat(notifications.markSent(id, current.token(), T0.plusSeconds(33))).isTrue();
        assertThat(notifications.markSent(id, current.token(), T0.plusSeconds(34))).as("only once").isFalse();
        assertThat(notifications.claimDue(5, T0.plusSeconds(1000), LEASE)).isEmpty();
        assertThat(jdbc.queryForObject("select status from notification where id = ?", String.class, id)).isEqualTo("SENT");
    }

    @Test
    void rescheduleRecordsTheErrorAndWaitsAndFailedIsTerminal() {
        Notification n = notification(UUID.randomUUID(), UUID.randomUUID(), NotificationKind.TRANSFER_SENT);
        notifications.insertIfAbsent(n, T0);
        ClaimedNotification c = notifications.claimDue(1, T0, LEASE).getFirst();
        assertThat(notifications.reschedule(n.id(), c.token(), T0.plusSeconds(60), "smtp down", T0)).isTrue();
        assertThat(jdbc.queryForObject("select last_error from notification where id = ?", String.class, n.id())).isEqualTo("smtp down");
        assertThat(notifications.claimDue(1, T0.plusSeconds(59), LEASE)).isEmpty();

        ClaimedNotification again = notifications.claimDue(1, T0.plusSeconds(60), LEASE).getFirst();
        assertThat(notifications.markFailed(n.id(), again.token(), "gave up", T0.plusSeconds(61))).isTrue();
        assertThat(notifications.claimDue(1, T0.plusSeconds(10_000), LEASE)).isEmpty();
    }

    @Test
    void theDatabaseRefusesASentNotificationWithoutADeliveryTime() {
        Notification n = notification(UUID.randomUUID(), UUID.randomUUID(), NotificationKind.TRANSFER_SENT);
        notifications.insertIfAbsent(n, T0);
        assertThatThrownBy(() -> jdbc.update("update notification set status = 'SENT' where id = ?", n.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- out-of-order delivery -------------------------------------------------------------------

    @Test
    void aFailedAttemptLeavesNoInboxRowSoTheRedeliveredEventIsProcessedFromScratch() {
        UUID payerAcc = UUID.randomUUID(), payeeAcc = UUID.randomUUID(), payer = UUID.randomUUID(), payee = UUID.randomUUID();
        var transfer = new ReceivedEvent.TransferCompleted(UUID.randomUUID(), T0, UUID.randomUUID(), null, payerAcc,
                payeeAcc, "10.00", "EUR");

        // 1) the transfer event overtakes the AccountOpened events
        assertThatThrownBy(() -> processor.process(transfer)).isInstanceOf(RecipientUnknownException.class);
        assertThat(count("inbox")).as("the failed attempt must not be remembered as processed").isZero();
        assertThat(count("notification")).isZero();

        // 2) one owner arrives, still not enough
        processor.process(new ReceivedEvent.AccountOpened(UUID.randomUUID(), T0, payerAcc, payer));
        assertThatThrownBy(() -> processor.process(transfer)).isInstanceOf(RecipientUnknownException.class);
        assertThat(count("notification")).as("no half-done work: not even the payer's message").isZero();

        // 3) everything is known: the redelivery now succeeds, exactly once
        processor.process(new ReceivedEvent.AccountOpened(UUID.randomUUID(), T0, payeeAcc, payee));
        assertThat(processor.process(transfer)).isEqualTo(ProcessingResult.PROCESSED);
        assertThat(processor.process(transfer)).isEqualTo(ProcessingResult.DUPLICATE);
        assertThat(count("notification")).isEqualTo(2);
    }
}
