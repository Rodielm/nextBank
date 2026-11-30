package com.nextbank.account.adapter.out.persistence;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "journal_transaction")
class JournalTransactionJpaEntity {

    @Id
    UUID id;
    @Column(nullable = false)
    UUID reference;
    @Column(nullable = false)
    String type;
    @Column(nullable = false, length = 3)
    String currency;
    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    @OneToMany(mappedBy = "transaction", cascade = CascadeType.PERSIST)
    List<LedgerEntryJpaEntity> entries = new ArrayList<>();

    protected JournalTransactionJpaEntity() {}
}
