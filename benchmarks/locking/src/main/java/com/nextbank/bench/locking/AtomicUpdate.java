package com.nextbank.bench.locking;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

/**
 * ADR-0005 option 3: no read at all. The DEBIT is one conditional statement,
 * {@code UPDATE ... SET balance = balance - ? WHERE id = ? AND balance - reserved >= ?}: zero rows updated means
 * "not enough money". The row lock and the check happen atomically inside the database.
 *
 * <p>With two accounts the ORDER of the two updates matters. {@code ordered = true} updates the lower id first (no
 * deadlocks, like the pessimistic strategy); {@code ordered = false} is the natural "debit, then credit" order, which
 * lets two opposing transfers wait for each other: the database detects it and kills one (deadlock, retried).
 */
final class AtomicUpdate implements Strategy {

    private final boolean ordered;

    AtomicUpdate(boolean ordered) {
        this.ordered = ordered;
    }

    @Override
    public String name() {
        return ordered ? "atomic-update-ordered" : "atomic-update-unordered";
    }

    @Override
    public Outcome attempt(Connection c, Transfer t) throws SQLException, RetryableConflict {
        try {
            boolean debitFirst = !ordered || t.from().compareTo(t.to()) < 0;
            for (int i = 0; i < 2; i++) {
                boolean debit = (i == 0) == debitFirst;
                if (debit && !debit(c, t.from(), t)) {
                    c.rollback();
                    return Outcome.INSUFFICIENT_FUNDS;
                }
                if (!debit) {
                    credit(c, t.to(), t);
                }
            }
            Strategy.appendJournal(c, t);
            c.commit();
            return Outcome.COMMITTED;
        } catch (SQLException e) {
            c.rollback();
            RetryableConflict conflict = Strategy.asConflict(e);
            if (conflict != null) {
                throw conflict;
            }
            throw e;
        }
    }

    private static boolean debit(Connection c, UUID account, Transfer t) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "update account set balance = balance - ?, version = version + 1 where id = ? and balance - reserved >= ?")) {
            p.setBigDecimal(1, t.amount());
            p.setObject(2, account);
            p.setBigDecimal(3, t.amount());
            return p.executeUpdate() == 1;
        }
    }

    private static void credit(Connection c, UUID account, Transfer t) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("update account set balance = balance + ?, version = version + 1 where id = ?")) {
            p.setBigDecimal(1, t.amount());
            p.setObject(2, account);
            p.executeUpdate();
        }
    }
}
