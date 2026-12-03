package com.nextbank.account.application;

/** The customer is blocked: no new outgoing money and no new accounts. Receiving money is still allowed. */
public class CustomerBlockedException extends RuntimeException {
    public CustomerBlockedException() {
        super("The customer is blocked");
    }
}
