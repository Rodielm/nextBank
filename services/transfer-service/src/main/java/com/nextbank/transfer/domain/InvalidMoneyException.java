package com.nextbank.transfer.domain;

/** Raised when a monetary value cannot be represented exactly in its currency. */
public class InvalidMoneyException extends RuntimeException {

    public InvalidMoneyException(String message) {
        super(message);
    }
}
