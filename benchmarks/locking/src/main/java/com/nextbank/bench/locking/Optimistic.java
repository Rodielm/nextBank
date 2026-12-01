package com.nextbank.bench.locking;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * ADR-0005 option 1: read both rows WITHOUT locking, compute, and write each back only if its version is unchanged
 * (the {@code @Version} pattern). A lost race rolls back and the whole transfer is retried. The version updates are
 * applied in ascending id order so that two optimistic writers cannot deadlock each other.
 */
final class Optimistic implements Strategy {

    @Override
    public String name() {
        return "optimistic-version";
    }

    @Override
    public Outcome attempt(Connection c, Transfer t) throws SQLException, RetryableConflict {
        try {
            BigDecimal fromBalance = null, toBalance = null, fromReserved = null;
            long fromVersion = 0, toVersion = 0;
            for (UUID id : new UUID[] {t.from(), t.to()}) {
                try (PreparedStatement p = c.prepareStatement("select balance, reserved, version from account where id = ?")) {
                    p.setObject(1, id);
                    try (ResultSet rs = p.executeQuery()) {
                        rs.next();
                        if (id.equals(t.from())) {
                            fromBalance = rs.getBigDecimal(1);
                            fromReserved = rs.getBigDecimal(2);
                            fromVersion = rs.getLong(3);
                        } else {
                            toBalance = rs.getBigDecimal(1);
                            toVersion = rs.getLong(3);
                        }
                    }
                }
            }
            if (fromBalance.subtract(fromReserved).compareTo(t.amount()) < 0) {
                c.rollback();
                return Outcome.INSUFFICIENT_FUNDS;
            }
            boolean fromFirst = t.from().compareTo(t.to()) < 0;
            for (int i = 0; i < 2; i++) {
                boolean writeFrom = (i == 0) == fromFirst;
                try (PreparedStatement p = c.prepareStatement(
                        "update account set balance = ?, version = version + 1 where id = ? and version = ?")) {
                    p.setBigDecimal(1, writeFrom ? fromBalance.subtract(t.amount()) : toBalance.add(t.amount()));
                    p.setObject(2, writeFrom ? t.from() : t.to());
                    p.setLong(3, writeFrom ? fromVersion : toVersion);
                    if (p.executeUpdate() == 0) {
                        c.rollback();
                        throw new RetryableConflict(RetryableConflict.Kind.OPTIMISTIC_VERSION);
                    }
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
}
