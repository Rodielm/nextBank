package com.nextbank.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

    @Test
    void normalizesScaleToCurrencyMinorUnits() {
        assertThat(Money.eur("10").amount()).isEqualByComparingTo("10.00").extracting(BigDecimal::scale).isEqualTo(2);
        assertThat(Money.eur("10.50").amount().scale()).isEqualTo(2);
        assertThat(Money.eur("1E+2").amount()).isEqualTo(new BigDecimal("100.00"));
    }

    @Test
    void equalsIgnoresInputScale() {
        assertThat(Money.eur("10")).isEqualTo(Money.eur("10.00")).hasSameHashCodeAs(Money.eur("10.00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.001", "10.005", "1.2345", "0.0000001"})
    void rejectsMoreDecimalsThanCurrencyAllowsInsteadOfRounding(String amount) {
        assertThatThrownBy(() -> Money.eur(amount)).isInstanceOf(InvalidMoneyException.class);
    }

    @Test
    void trailingZerosBeyondScaleAreNotPrecisionLoss() {
        assertThat(Money.eur("10.500")).isEqualTo(Money.eur("10.50"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "", "1,5", "NaN"})
    void rejectsMalformedAmounts(String amount) {
        assertThatThrownBy(() -> Money.eur(amount)).isInstanceOf(InvalidMoneyException.class);
    }

    @Test
    void rejectsUnknownCurrencyAndNulls() {
        assertThatThrownBy(() -> Money.of("1.00", "ZZZ")).isInstanceOf(InvalidMoneyException.class);
        assertThatThrownBy(() -> new Money(null, Currency.getInstance("EUR"))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Money(BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void addsAndSubtractsExactly() {
        // 0.10 + 0.20 is the classic float trap; BigDecimal must give exactly 0.30
        assertThat(Money.eur("0.10").plus(Money.eur("0.20"))).isEqualTo(Money.eur("0.30"));
        assertThat(Money.eur("10.00").minus(Money.eur("0.01"))).isEqualTo(Money.eur("9.99"));
    }

    @Test
    void mixedCurrenciesAreRejectedEverywhere() {
        Money eur = Money.eur("1.00");
        Money usd = Money.of("1.00", "USD");
        assertThatThrownBy(() -> eur.plus(usd)).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> eur.minus(usd)).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> eur.compareTo(usd)).isInstanceOf(CurrencyMismatchException.class);
        assertThat(eur).isNotEqualTo(usd);
    }

    @Test
    void signPredicates() {
        assertThat(Money.eur("0.01").isPositive()).isTrue();
        assertThat(Money.eur("0").isPositive()).isFalse();
        assertThat(Money.eur("0.00").isZero()).isTrue();
        assertThat(Money.eur("-0.01").isNegative()).isTrue();
        assertThat(Money.eur("5.00").negate()).isEqualTo(Money.eur("-5.00"));
    }

    @Test
    void zeroIsAnIdentityAndPlusMinusAreInverse() {
        Money m = Money.eur("123.45");
        Money zero = Money.zero(Currency.getInstance("EUR"));
        assertThat(m.plus(zero)).isEqualTo(m);
        assertThat(m.minus(m)).isEqualTo(zero);
        assertThat(m.plus(m.negate()).isZero()).isTrue();
    }

    @Test
    void additionIsCommutativeAndAssociativeForRandomAmounts() {
        Random rnd = new Random(42); // fixed seed: reproducible
        for (int i = 0; i < 2_000; i++) {
            Money a = cents(rnd), b = cents(rnd), c = cents(rnd);
            assertThat(a.plus(b)).isEqualTo(b.plus(a));
            assertThat(a.plus(b).plus(c)).isEqualTo(a.plus(b.plus(c)));
            assertThat(a.plus(b).minus(b)).isEqualTo(a);
        }
    }

    @Test
    void compareToOrdersByAmount() {
        assertThat(Money.eur("1.00")).isLessThan(Money.eur("1.01")).isEqualByComparingTo(Money.eur("1"));
    }

    @Test
    void toStringIsReadable() {
        assertThat(Money.eur("5")).hasToString("5.00 EUR");
    }

    private static Money cents(Random rnd) {
        return new Money(BigDecimal.valueOf(rnd.nextLong(-1_000_000_000L, 1_000_000_000L), 2), Currency.getInstance("EUR"));
    }
}
