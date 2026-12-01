package com.nextbank.bench.locking;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** A benchmark of a wrong strategy is worthless: every strategy must keep the money invariants under contention. */
class StrategiesTest {

    static Database db;

    @BeforeAll
    static void start() {
        db = new Database(Path.of("../../services/account-service/src/main/resources/db/migration"));
    }

    @AfterAll
    static void stop() {
        db.close();
    }

    static List<Strategy> strategies() {
        return Strategies.ALL;
    }

    @ParameterizedTest
    @MethodSource("strategies")
    void keepsEveryInvariantUnderHeavyContention(Strategy strategy) throws Exception {
        // 5 accounts, 16 threads, the whole run is verified by Runner (it throws if an invariant breaks)
        RunResult r = new Runner(db).run(strategy, new Workload("test-high", 5, 0, "test"), 16, 1, Duration.ofMillis(500), Duration.ofSeconds(3));
        assertThat(r.committed()).isPositive();
        assertThat(r.gaveUp()).isZero();
    }

    @ParameterizedTest
    @MethodSource("strategies")
    void keepsEveryInvariantWithAHotAccount(Strategy strategy) throws Exception {
        RunResult r = new Runner(db).run(strategy, new Workload("test-hot", 50, 0.8, "test"), 16, 1, Duration.ofMillis(500), Duration.ofSeconds(3));
        assertThat(r.committed()).isPositive();
    }

    @ParameterizedTest
    @MethodSource("strategies")
    void refusesToOverdrawAndWritesNothingWhenItRefuses(Strategy strategy) throws Exception {
        db.template(2);
        String name = db.newRun(2);
        try (Connection c = db.connect(name)) {
            c.setAutoCommit(false);
            List<UUID> ids = db.template(2);
            Transfer tooMuch = new Transfer(UUID.randomUUID(), ids.get(0), ids.get(1), new BigDecimal("10000.01"));
            assertThat(strategy.attempt(c, tooMuch)).isEqualTo(Outcome.INSUFFICIENT_FUNDS);
            Transfer exactlyAll = new Transfer(UUID.randomUUID(), ids.get(0), ids.get(1), new BigDecimal("10000.00"));
            assertThat(strategy.attempt(c, exactlyAll)).isEqualTo(Outcome.COMMITTED);
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                    "select (select balance from account where id = '" + ids.get(0) + "'), (select balance from account where id = '" + ids.get(1) + "'), "
                            + "(select count(*) from journal_transaction)")) {
                rs.next();
                assertThat(rs.getBigDecimal(1)).isEqualByComparingTo("0");
                assertThat(rs.getBigDecimal(2)).isEqualByComparingTo("20000.00");
                assertThat(rs.getLong(3)).isEqualTo(1); // the refused transfer left nothing behind
            }
        } finally {
            db.drop(name);
        }
    }
}
