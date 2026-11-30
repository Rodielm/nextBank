package com.nextbank.transfer.domain;

import java.util.Currency;

/** Raised when an operation mixes two different currencies. Conversion is out of scope. */
public class CurrencyMismatchException extends RuntimeException {

    public CurrencyMismatchException(Currency left, Currency right) {
        super("Currency mismatch: " + left + " vs " + right);
    }
}
