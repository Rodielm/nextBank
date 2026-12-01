package com.nextbank.notification.application;

import com.nextbank.notification.application.port.AccountOwnerRepository;
import com.nextbank.notification.application.port.ContactRepository;
import com.nextbank.notification.application.port.InboxRepository;
import com.nextbank.notification.application.port.NotificationRepository;
import com.nextbank.notification.application.port.TransactionRunner;
import com.nextbank.notification.domain.RecipientUnknownException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes one event, idempotently.
 *
 * <p>The inbox row and every effect of the event are written in ONE transaction. Therefore:
 * a duplicate finds its inbox row and does nothing; a failure (e.g. an owner not known yet) rolls the inbox row
 * back too, so the redelivered message is processed from scratch. Sending the email is deliberately NOT done
 * here: it is an external side effect that cannot join a database transaction, so it is queued as a PENDING
 * notification and sent by {@link NotificationDispatcher}.
 */
public class EventProcessor {

    private static final Logger log = LoggerFactory.getLogger(EventProcessor.class);

    private final InboxRepository inbox;
    private final AccountOwnerRepository owners;
    private final ContactRepository contacts;
    private final NotificationRepository notifications;
    private final TransactionRunner transactions;
    private final NotificationFactory factory;
    private final Clock clock;

    public EventProcessor(InboxRepository inbox, AccountOwnerRepository owners, ContactRepository contacts,
            NotificationRepository notifications, TransactionRunner transactions, NotificationFactory factory,
            Clock clock) {
        this.inbox = inbox;
        this.owners = owners;
        this.contacts = contacts;
        this.notifications = notifications;
        this.transactions = transactions;
        this.factory = factory;
        this.clock = clock;
    }

    public ProcessingResult process(ReceivedEvent event) {
        if (event instanceof ReceivedEvent.Ignored ignored) {
            log.debug("Ignoring event {} of unhandled type {}", ignored.eventId(), ignored.eventType());
            return ProcessingResult.IGNORED;
        }
        return transactions.inTransaction(() -> {
            Instant now = clock.instant();
            if (!inbox.recordIfNew(event.eventId(), now)) {
                log.info("Event {} was already processed; skipping the duplicate", event.eventId());
                return ProcessingResult.DUPLICATE;
            }
            switch (event) {
                case ReceivedEvent.AccountOpened e -> owners.upsert(e.accountId(), e.customerId(), now);
                case ReceivedEvent.CustomerContactLearned e ->
                    contacts.upsertIfNewer(e.customerId(), e.email(), e.occurredAt(), now);
                case ReceivedEvent.TransferCompleted e -> {
                    // the initiator is who asked (and, the ledger having checked, owns the source); older events lack it
                    UUID payer = e.initiatedBy() != null ? e.initiatedBy() : ownerOf(e.fromAccountId());
                    UUID payee = ownerOf(e.toAccountId());
                    notifications.insertIfAbsent(factory.sent(e, payer), now);
                    notifications.insertIfAbsent(factory.received(e, payee), now);
                }
                case ReceivedEvent.TransferFailed e -> {
                    // the failure is told to whoever TRIED it, which is not necessarily the owner of the source
                    // account: someone refused for not owning it must not alert the real owner with a confusing notice
                    UUID recipient = e.initiatedBy() != null ? e.initiatedBy() : ownerOf(e.fromAccountId());
                    notifications.insertIfAbsent(factory.failed(e, recipient), now);
                }
                case ReceivedEvent.Ignored e -> throw new IllegalStateException("handled above");
            }
            return ProcessingResult.PROCESSED;
        });
    }

    private UUID ownerOf(UUID accountId) {
        return owners.findCustomer(accountId).orElseThrow(() -> new RecipientUnknownException(accountId));
    }
}
