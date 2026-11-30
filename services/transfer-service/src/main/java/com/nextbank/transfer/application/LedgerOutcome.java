package com.nextbank.transfer.application;

import com.nextbank.transfer.domain.FailureCode;
import java.util.UUID;

/** A DEFINITIVE answer from the ledger. Anything less definitive is a {@link LedgerUnavailableException}. */
public sealed interface LedgerOutcome {

    /** The ledger executed the transfer (now, or earlier: a replay is reported identically). */
    record Executed(UUID ledgerTransactionId) implements LedgerOutcome {}

    /** The ledger refused; no money moved. */
    record Rejected(FailureCode code) implements LedgerOutcome {}
}
