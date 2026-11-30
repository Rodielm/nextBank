package com.nextbank.transfer.domain;

public enum TransferStatus {
    /** Accepted and durably recorded; the ledger outcome is not known yet. */
    PENDING,
    /** The ledger executed the transfer exactly once. Terminal. */
    COMPLETED,
    /** The ledger definitively refused the transfer; no money moved. Terminal. */
    FAILED;

    public boolean isTerminal() {
        return this != PENDING;
    }
}
