package com.nextbank.account.application.security;

public enum Role {
    /** A bank customer: acts on their own accounts only. */
    CUSTOMER,
    /** A bank operator: administrative operations and simulated funding. */
    ADMIN,
    /** A service identity (client credentials) allowed to call the internal ledger API. */
    LEDGER_CLIENT
}
