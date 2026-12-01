package com.nextbank.customer.domain;

public enum CustomerStatus {
    ACTIVE,
    /** Blocked by an operator: the profile can still be read but no longer changed. */
    BLOCKED
}
