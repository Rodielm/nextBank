package com.nextbank.account.domain;

public enum JournalType {
    /** Simulated money creation: customer credit against the FUNDING account. */
    FUNDING,
    /** Movement between two customer accounts. The FUNDING account can never take part. */
    TRANSFER;

    public boolean allows(AccountKind kind) {
        return switch (this) {
            case FUNDING -> true;
            case TRANSFER -> kind == AccountKind.CUSTOMER;
        };
    }
}
