package com.nextbank.customer.application;

public class EmailAlreadyUsedException extends RuntimeException {

    public EmailAlreadyUsedException() {
        // generic on purpose: do not confirm which account owns an address
        super("This email address cannot be used");
    }
}
