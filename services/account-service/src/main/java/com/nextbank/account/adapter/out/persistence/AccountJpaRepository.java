package com.nextbank.account.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

interface AccountJpaRepository extends JpaRepository<AccountJpaEntity, UUID> {

    /** SELECT ... FOR UPDATE with a bounded wait, so a stuck lock fails fast instead of hanging forever. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select a from AccountJpaEntity a where a.id = :id")
    Optional<AccountJpaEntity> findByIdForUpdate(@Param("id") UUID id);

    List<AccountJpaEntity> findByCustomerIdOrderById(UUID customerId, Pageable page);

    List<AccountJpaEntity> findByCustomerIdAndIdGreaterThanOrderById(UUID customerId, UUID after, Pageable page);

    @Query("select a.customerId from AccountJpaEntity a where a.id = :id")
    Optional<UUID> findOwnerId(@Param("id") UUID id);

    @Query("select a.id from AccountJpaEntity a where a.kind = :kind and a.currency = :currency")
    Optional<UUID> findIdByKindAndCurrency(@Param("kind") String kind, @Param("currency") String currency);
}
