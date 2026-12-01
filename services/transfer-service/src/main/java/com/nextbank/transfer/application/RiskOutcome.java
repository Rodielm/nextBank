package com.nextbank.transfer.application;

/** A DEFINITIVE decision of the risk service. */
public sealed interface RiskOutcome {

    record Approved() implements RiskOutcome {}

    /** @param reason the risk service's reason code (informational: it is logged, not exposed to customers) */
    record Rejected(String reason) implements RiskOutcome {}
}
