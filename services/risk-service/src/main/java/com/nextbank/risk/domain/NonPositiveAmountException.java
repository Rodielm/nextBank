package com.nextbank.risk.domain;

public class NonPositiveAmountException extends RuntimeException {
    public NonPositiveAmountException(Money amount) {
        super("Amount must be strictly positive but was " + amount);
    }
}
