package com.nextbank.account.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "ledger_entry")
class LedgerEntryJpaEntity {

    @Id
    UUID id;
    @ManyToOne(optional = false)
    @JoinColumn(name = "transaction_id")
    JournalTransactionJpaEntity transaction;
    @Column(name = "account_id", nullable = false)
    UUID accountId;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal amount;
    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    protected LedgerEntryJpaEntity() {}
}
