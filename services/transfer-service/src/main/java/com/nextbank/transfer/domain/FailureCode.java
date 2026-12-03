package com.nextbank.transfer.domain;

/** Why a transfer FAILED. Only definitive ledger answers appear here; technical trouble is retried instead. */
public enum FailureCode {
    INSUFFICIENT_FUNDS,
    ACCOUNT_NOT_FOUND,
    ACCOUNT_NOT_ACTIVE,
    REJECTED_BY_LEDGER,
    /** The initiator does not own the source account (or it does not exist: the two are indistinguishable). */
    NOT_AUTHORIZED,
    LEDGER_PROTOCOL_ERROR,
    /** The risk service refused the transfer (saga path). The held funds were released. */
    RISK_REJECTED,
    /** The funds were no longer held when the transfer needed them (saga path): the hold expired. */
    HOLD_EXPIRED,
    /** The sender is blocked (ADR-0015). Nothing moved, nothing is held. */
    CUSTOMER_BLOCKED
}
