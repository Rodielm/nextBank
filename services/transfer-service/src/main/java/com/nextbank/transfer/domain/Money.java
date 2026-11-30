package com.nextbank.transfer.domain;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;

/**
 * Immutable monetary amount bound to a currency.
 *
 * <p>Invariants: the amount is always held at the currency's minor-unit scale (EUR: 2) and is never
 * rounded implicitly - an input with more decimals than the currency allows is rejected. The value may
 * be negative because ledger arithmetic is signed; "amount must be positive" is a rule of the use case,
 * checked through {@link #isPositive()}. There is deliberately no factory taking {@code double}.
 */
public record Money(BigDecimal amount, Currency currency) implements Comparable<Money> {

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        int digits = currency.getDefaultFractionDigits();
        if (digits < 0) {
            throw new InvalidMoneyException("Currency has no defined minor units: " + currency);
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() > digits) {
            throw new InvalidMoneyException(
                    "Amount " + amount.toPlainString() + " has more than " + digits + " decimals for " + currency);
        }
        amount = stripped.setScale(digits); // widening the scale is exact: no rounding happens
    }

    public static Money of(String amount, String currencyCode) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currencyCode, "currencyCode");
        try {
            return new Money(new BigDecimal(amount), Currency.getInstance(currencyCode));
        } catch (IllegalArgumentException e) { // NumberFormatException or unknown currency code
            throw new InvalidMoneyException("Invalid money: " + amount + " " + currencyCode);
        }
    }

    public static Money eur(String amount) {
        return of(amount, "EUR");
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO, currency);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public Money negate() {
        return new Money(amount.negate(), currency);
    }

    public boolean isPositive() {
        return amount.signum() > 0;
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return amount.compareTo(other.amount);
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new CurrencyMismatchException(currency, other.currency);
        }
    }

    @Override
    public String toString() {
        return amount.toPlainString() + " " + currency.getCurrencyCode();
    }
}
