package com.nextbank.account.domain;

public enum AccountKind {
    /** A customer-owned account. Its balance can never be negative (no overdraft in the MVP). */
    CUSTOMER,
    /** Internal counter-party of simulated funding; its balance is the negative of all money created. */
    FUNDING
}
