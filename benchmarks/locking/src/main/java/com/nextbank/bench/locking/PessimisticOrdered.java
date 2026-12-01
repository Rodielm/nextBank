package com.nextbank.bench.locking;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * What the Account Service does today (ADR-0005 option 2): lock both rows with SELECT ... FOR UPDATE in ASCENDING id
 * order, so opposing transfers can never deadlock, then check, update and append.
 */
final class PessimisticOrdered implements Strategy {

    @Override
    public String name() {
        return "pessimistic-ordered";
    }

    @Override
    public Outcome attempt(Connection c, Transfer t) throws SQLException, RetryableConflict {
        try {
            UUID first = t.from().compareTo(t.to()) < 0 ? t.from() : t.to();
            UUID second = first.equals(t.from()) ? t.to() : t.from();
            BigDecimal available = null;
            for (UUID id : new UUID[] {first, second}) {
                try (PreparedStatement p = c.prepareStatement("select balance - reserved from account where id = ? for update")) {
                    p.setObject(1, id);
                    try (ResultSet rs = p.executeQuery()) {
                        rs.next();
                        if (id.equals(t.from())) {
                            available = rs.getBigDecimal(1);
                        }
                    }
                }
            }
            if (available.compareTo(t.amount()) < 0) {
                c.rollback();
                return Outcome.INSUFFICIENT_FUNDS;
            }
            for (UUID id : new UUID[] {first, second}) {
                BigDecimal delta = id.equals(t.from()) ? t.amount().negate() : t.amount();
                try (PreparedStatement p = c.prepareStatement("update account set balance = balance + ?, version = version + 1 where id = ?")) {
                    p.setBigDecimal(1, delta);
                    p.setObject(2, id);
                    p.executeUpdate();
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
