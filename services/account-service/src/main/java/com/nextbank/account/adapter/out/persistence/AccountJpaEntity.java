package com.nextbank.account.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Persistence model, deliberately separate from the domain Account. Never exposed through the API. */
@Entity
@Table(name = "account")
class AccountJpaEntity {

    @Id
    UUID id;
    @Column(name = "customer_id")
    UUID customerId;
    @Column(nullable = false)
    String kind;
    @Column(nullable = false, length = 3)
    String currency;
    @Column(nullable = false)
    String status;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal balance;
    @Column(nullable = false, precision = 19, scale = 2)
    BigDecimal reserved;
    @Version
    Long version;
    @Column(name = "opened_at", nullable = false)
    Instant openedAt;

    protected AccountJpaEntity() {}
}
