package com.nextbank.bench.locking;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A throwaway PostgreSQL (the same image as the services) with the REAL account schema: the production Flyway scripts
 * are applied as they are, so triggers, the append-only ledger, the deferred "journal must balance" constraint and the
 * CHECK constraints all cost what they cost in production. Each run gets its own database cloned from a seeded template.
 */
final class Database implements AutoCloseable {

    static final String IMAGE = "postgres:17.6";
    private static final String[] MIGRATIONS = {"V1__accounts_and_ledger.sql", "V2__funding_account.sql", "V4__fund_holds.sql"};

    private final PostgreSQLContainer container = new PostgreSQLContainer(DockerImageName.parse(IMAGE));
    private final boolean durable;
    private final Path migrationDir;
    private final Map<Integer, List<UUID>> templates = new HashMap<>();
    private final AtomicInteger runs = new AtomicInteger();

    Database(Path migrationDir) {
        this(migrationDir, true);
    }

    /**
     * @param durable true (the default) keeps PostgreSQL's own default {@code fsync=on}. The Testcontainers image
     *        silently turns fsync OFF, which would hide the cost of a durable commit, so it is set explicitly.
     */
    Database(Path migrationDir, boolean durable) {
        this.migrationDir = migrationDir;
        this.durable = durable;
        container.withCommand("postgres", "-c", "fsync=" + (durable ? "on" : "off"));
        container.start();
    }

    private String url(String db) {
        return "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + db + "?reWriteBatchedInserts=true";
    }

    Connection connect(String db) throws SQLException {
        return DriverManager.getConnection(url(db), container.getUsername(), container.getPassword());
    }

    /** Creates (once) a database with the schema and {@code accounts} funded customer accounts; returns their ids, sorted. */
    synchronized List<UUID> template(int accounts) throws SQLException, IOException {
        List<UUID> known = templates.get(accounts);
        if (known != null) {
            return known;
        }
        String name = "tmpl_" + accounts;
        try (Connection admin = connect("postgres"); Statement st = admin.createStatement()) {
            st.execute("create database " + name);
        }
        List<UUID> ids = new ArrayList<>();
        try (Connection c = connect(name)) {
            for (String file : MIGRATIONS) {
                try (Statement st = c.createStatement()) {
                    st.execute(Files.readString(migrationDir.resolve(file)));
                }
            }
            c.setAutoCommit(false);
            try (PreparedStatement p = c.prepareStatement(
                    "insert into account (id, customer_id, kind, currency, status, balance, version, opened_at) "
                            + "values (?, ?, 'CUSTOMER', 'EUR', 'OPEN', ?, 0, ?)")) {
                for (int i = 0; i < accounts; i++) {
                    UUID id = UUID.randomUUID();
                    ids.add(id);
                    p.setObject(1, id);
                    p.setObject(2, UUID.randomUUID());
                    p.setBigDecimal(3, Workload.INITIAL_BALANCE);
                    p.setTimestamp(4, Timestamp.from(Instant.now()));
                    p.addBatch();
                }
                p.executeBatch();
            }
            c.commit();
            try (Statement st = c.createStatement()) {
                st.execute("analyze");
            }
        }
        ids.sort(null);
        templates.put(accounts, ids);
        return ids;
    }

    /** A fresh copy of the seeded template: every run starts from the same state. */
    String newRun(int accounts) throws SQLException {
        String name = "run_" + runs.incrementAndGet();
        try (Connection admin = connect("postgres"); Statement st = admin.createStatement()) {
            st.execute("create database " + name + " template tmpl_" + accounts);
        }
        return name;
    }

    void drop(String name) throws SQLException {
        try (Connection admin = connect("postgres"); Statement st = admin.createStatement()) {
            st.execute("drop database " + name + " with (force)");
        }
    }

    String describe() throws SQLException {
        StringBuilder sb = new StringBuilder();
        try (Connection c = connect("postgres"); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("select version()")) {
                rs.next();
                sb.append(rs.getString(1).split(" on ")[0]).append("; ");
            }
            for (String setting : new String[] {"shared_buffers", "max_connections", "synchronous_commit", "fsync", "wal_level", "default_transaction_isolation"}) {
                try (ResultSet rs = st.executeQuery("show " + setting)) {
                    rs.next();
                    sb.append(setting).append('=').append(rs.getString(1)).append(' ');
                }
            }
        }
        return sb.toString().trim();
    }

    /** The invariants that make a benchmark result meaningful: a run that violates one is discarded as a bug. */
    static void assertInvariants(Connection c, int accounts, long committed) throws SQLException {
        check(c, "customer accounts that are negative or have reserved funds",
                "select count(*) from account where kind = 'CUSTOMER' and (balance < 0 or reserved <> 0)", BigDecimal.ZERO);
        check(c, "money created or destroyed (sum of customer balances minus the initial total)",
                "select coalesce(sum(balance), 0) - " + Workload.INITIAL_BALANCE.multiply(BigDecimal.valueOf(accounts)).toPlainString()
                        + " from account where kind = 'CUSTOMER'", BigDecimal.ZERO);
        check(c, "ledger entries do not sum to zero", "select coalesce(sum(amount), 0) from ledger_entry", BigDecimal.ZERO);
        check(c, "accounts whose balance differs from initial + sum of their entries",
                "select count(*) from account a where a.kind = 'CUSTOMER' and a.balance <> " + Workload.INITIAL_BALANCE.toPlainString()
                        + " + coalesce((select sum(e.amount) from ledger_entry e where e.account_id = a.id), 0)", BigDecimal.ZERO);
        check(c, "journal transactions minus committed transfers (a transfer applied twice or lost)",
                "select count(*) - " + committed + " from journal_transaction", BigDecimal.ZERO);
        check(c, "ledger entries minus 2 x committed transfers", "select count(*) - " + (2 * committed) + " from ledger_entry", BigDecimal.ZERO);
    }

    private static void check(Connection c, String what, String sql, BigDecimal expected) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            BigDecimal actual = rs.getBigDecimal(1);
            if (actual.compareTo(expected) != 0) {
                throw new IllegalStateException("INVARIANT VIOLATED: " + what + ": expected " + expected + " but was " + actual);
            }
        }
    }

    @Override
    public void close() {
        container.stop();
    }
}
