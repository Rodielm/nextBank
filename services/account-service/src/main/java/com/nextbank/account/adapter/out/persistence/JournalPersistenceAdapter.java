package com.nextbank.account.adapter.out.persistence;

import com.nextbank.account.application.port.JournalRepository;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.JournalTransaction;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.LedgerEntry;
import com.nextbank.account.domain.Money;
import jakarta.persistence.EntityManager;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class JournalPersistenceAdapter implements JournalRepository {

    private final EntityManager em;
    private final JournalJpaRepository jpa;

    JournalPersistenceAdapter(EntityManager em, JournalJpaRepository jpa) {
        this.em = em;
        this.jpa = jpa;
    }

    @Override
    public void append(JournalTransaction tx) {
        JournalTransactionJpaEntity journal = new JournalTransactionJpaEntity();
        journal.id = tx.id();
        journal.reference = tx.reference();
        journal.type = tx.type().name();
        journal.currency = tx.currency().getCurrencyCode();
        journal.createdAt = tx.createdAt();
        for (LedgerEntry entry : tx.entries()) {
            LedgerEntryJpaEntity e = new LedgerEntryJpaEntity();
            e.id = entry.id();
            e.transaction = journal;
            e.accountId = entry.accountId().value();
            e.amount = entry.amount().amount();
            e.createdAt = tx.createdAt();
            journal.entries.add(e);
        }
        em.persist(journal); // persist (not merge): rows are always new, so no SELECT-before-INSERT
    }

    @Override
    public Optional<JournalTransaction> findByReference(UUID reference) {
        return jpa.findByReference(reference).map(JournalPersistenceAdapter::toDomain);
    }

    private static JournalTransaction toDomain(JournalTransactionJpaEntity j) {
        Currency currency = Currency.getInstance(j.currency);
        var entries = j.entries.stream()
                .map(e -> new LedgerEntry(e.id, new AccountId(e.accountId), new Money(e.amount, currency))).toList();
        return new JournalTransaction(j.id, j.reference, JournalType.valueOf(j.type), currency, j.createdAt, entries);
    }
}
