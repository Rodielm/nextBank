package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;

/** Whole-database ledger invariants, usable after any test that moves money. */
final class LedgerAssertions {

    private LedgerAssertions() {}

    static void assertLedgerConsistent(JdbcTemplate jdbc) {
        // I5/I8: money is neither created nor destroyed
        assertThat(jdbc.queryForObject("select coalesce(sum(amount), 0) from ledger_entry", BigDecimal.class))
                .as("sum of all ledger entries").isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select coalesce(sum(balance), 0) from account", BigDecimal.class))
                .as("sum of all account balances").isEqualByComparingTo("0");
        // ADR-0003: the stored balance never drifts from the ledger
        assertThat(jdbc.queryForObject("select count(*) from account a where a.balance <> "
                + "coalesce((select sum(e.amount) from ledger_entry e where e.account_id = a.id), 0)", Integer.class))
                .as("accounts whose balance differs from the sum of their entries").isZero();
        // I4: no customer is overdrawn
        assertThat(jdbc.queryForObject("select count(*) from account where kind = 'CUSTOMER' and balance < 0", Integer.class))
                .as("overdrawn customer accounts").isZero();
    }
}
