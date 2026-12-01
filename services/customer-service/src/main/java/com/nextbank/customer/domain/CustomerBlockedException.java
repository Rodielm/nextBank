package com.nextbank.customer.domain;

public class CustomerBlockedException extends RuntimeException {

    public CustomerBlockedException() {
        super("The customer is blocked and cannot change the profile");
    }
}
