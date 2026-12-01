package com.nextbank.transfer.application.security;

public enum Role {
    /** A bank customer: initiates and reads their own transfers. */
    CUSTOMER,
    /** A bank operator: may read any transfer. Cannot initiate one: nobody moves money they do not own. */
    ADMIN
}
