package com.nextbank.transfer.domain;

public class NonPositiveAmountException extends RuntimeException {
    public NonPositiveAmountException(Money amount) {
        super("Amount must be strictly positive but was " + amount);
    }
}
