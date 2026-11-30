package com.nextbank.account.application;

import java.util.Currency;

public class UnsupportedCurrencyException extends RuntimeException {
    public UnsupportedCurrencyException(Currency currency) {
        super("Currency not supported: " + currency);
    }
}
