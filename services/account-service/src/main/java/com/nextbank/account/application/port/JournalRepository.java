package com.nextbank.account.application.port;

import com.nextbank.account.domain.JournalTransaction;
import java.util.Optional;
import java.util.UUID;

/** Outbound port: the append-only ledger. There is deliberately no update or delete operation. */
public interface JournalRepository {

    void append(JournalTransaction transaction);

    Optional<JournalTransaction> findByReference(UUID reference);
}
