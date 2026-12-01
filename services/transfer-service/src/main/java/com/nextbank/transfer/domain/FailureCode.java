package com.nextbank.transfer.domain;

/** Why a transfer FAILED. Only definitive ledger answers appear here; technical trouble is retried instead. */
public enum FailureCode {
    INSUFFICIENT_FUNDS,
    ACCOUNT_NOT_FOUND,
    ACCOUNT_NOT_ACTIVE,
    REJECTED_BY_LEDGER,
    /** The initiator does not own the source account (or it does not exist: the two are indistinguishable). */
    NOT_AUTHORIZED,
    LEDGER_PROTOCOL_ERROR
}
