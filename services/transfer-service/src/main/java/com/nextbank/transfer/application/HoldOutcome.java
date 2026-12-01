package com.nextbank.transfer.application;

import com.nextbank.transfer.domain.FailureCode;
import java.util.UUID;

/** A DEFINITIVE answer of the ledger about the fund hold of one transfer. */
public sealed interface HoldOutcome {

    /** The money is set aside (now, or by an earlier identical request). */
    record Held() implements HoldOutcome {}

    /** The held money moved; {@code ledgerTransactionId} names the journal transaction (a replay says the same). */
    record Settled(UUID ledgerTransactionId) implements HoldOutcome {}

    /** The money was given back. */
    record Released() implements HoldOutcome {}

    /** Settlement refused because the hold expired: the money may already be spendable again. */
    record Expired() implements HoldOutcome {}

    /** The ledger has no such hold. For a release this means "nothing to give back". */
    record Absent() implements HoldOutcome {}

    /** The ledger refused for a business reason; nothing was changed. */
    record Rejected(FailureCode code) implements HoldOutcome {}
}
