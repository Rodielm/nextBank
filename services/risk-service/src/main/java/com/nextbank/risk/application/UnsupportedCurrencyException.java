package com.nextbank.risk.application;

public class UnsupportedCurrencyException extends RuntimeException {
    public UnsupportedCurrencyException(String currency) {
        super("Currency " + currency + " is not supported");
    }
}
