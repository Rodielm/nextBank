package com.nextbank.customer.domain;

/** A profile field violates a business rule (blank name, malformed address...). */
public class InvalidCustomerException extends RuntimeException {

    public InvalidCustomerException(String message) {
        super(message);
    }
}
