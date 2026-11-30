package com.nextbank.account.adapter.out.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface JournalJpaRepository extends JpaRepository<JournalTransactionJpaEntity, UUID> {

    Optional<JournalTransactionJpaEntity> findByReference(UUID reference);
}
