package com.nextbank.customer.application.security;

public enum Role {
    /** A bank customer: acts on their own profile only. */
    CUSTOMER,
    /** A bank operator: reads any profile and may block or unblock it. */
    ADMIN
}
