package com.nextbank.bench.locking;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * A way of making the two balance updates of a transfer safe under concurrency. Every strategy writes EXACTLY the same
 * rows (two balances with a version bump, one journal transaction, two ledger entries), so that the comparison is
 * about concurrency control and nothing else. {@link #attempt} runs one transaction: it commits, answers a business
 * refusal, or rolls back and throws {@link RetryableConflict}.
 */
interface Strategy {

    String name();

    Outcome attempt(Connection c, Transfer t) throws SQLException, RetryableConflict;

    /** The journal and its two ledger entries: identical for every strategy. */
    static void appendJournal(Connection c, Transfer t) throws SQLException {
        UUID tx = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        try (PreparedStatement p = c.prepareStatement(
                "insert into journal_transaction (id, reference, type, currency, created_at) values (?, ?, 'TRANSFER', 'EUR', ?)")) {
            p.setObject(1, tx);
            p.setObject(2, t.reference());
            p.setTimestamp(3, now);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement(
                "insert into ledger_entry (id, transaction_id, account_id, amount, created_at) values (?, ?, ?, ?, ?)")) {
            p.setObject(1, UUID.randomUUID());
            p.setObject(2, tx);
            p.setObject(3, t.from());
            p.setBigDecimal(4, t.amount().negate());
            p.setTimestamp(5, now);
            p.addBatch();
            p.setObject(1, UUID.randomUUID());
            p.setObject(2, tx);
            p.setObject(3, t.to());
            p.setBigDecimal(4, t.amount());
            p.setTimestamp(5, now);
            p.addBatch();
            p.executeBatch();
        }
    }

    /** Maps the database's own conflict signals to a retryable conflict; anything else is a real failure. */
    static RetryableConflict asConflict(SQLException e) {
        return switch (e.getSQLState() == null ? "" : e.getSQLState()) {
            case "40P01" -> new RetryableConflict(RetryableConflict.Kind.DEADLOCK);
            case "40001" -> new RetryableConflict(RetryableConflict.Kind.SERIALIZATION);
            case "55P03" -> new RetryableConflict(RetryableConflict.Kind.LOCK_TIMEOUT);
            default -> null;
        };
    }
}
