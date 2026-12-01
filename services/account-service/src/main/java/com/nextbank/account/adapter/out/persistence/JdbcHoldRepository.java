package com.nextbank.account.adapter.out.persistence;

import com.nextbank.account.application.port.HoldRepository;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.FundHold;
import com.nextbank.account.domain.HoldStatus;
import com.nextbank.account.domain.Money;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL, bound parameters only. The row lock and the status guard make every resolution single-winner. */
@Repository
class JdbcHoldRepository implements HoldRepository {

    private static final String COLUMNS = """
            transfer_id, account_id, to_account_id, initiated_by, amount, currency, status, created_at, expires_at,
            resolved_at""";

    private final JdbcClient jdbc;

    JdbcHoldRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(FundHold h) {
        return jdbc.sql("""
                insert into fund_hold (transfer_id, account_id, to_account_id, initiated_by, amount, currency, status,
                                       created_at, expires_at)
                values (:id, :from, :to, :by, :amount, :currency, :status, :created, :expires)
                on conflict (transfer_id) do nothing""")
                .param("id", h.transferId()).param("from", h.accountId().value()).param("to", h.toAccountId().value())
                .param("by", h.initiatedBy()).param("amount", h.amount().amount())
                .param("currency", h.amount().currency().getCurrencyCode()).param("status", h.status().name())
                .param("created", utc(h.createdAt())).param("expires", utc(h.expiresAt())).update() == 1;
    }

    @Override
    public Optional<FundHold> find(UUID transferId) {
        return jdbc.sql("select " + COLUMNS + " from fund_hold where transfer_id = :id").param("id", transferId)
                .query(JdbcHoldRepository::map).optional();
    }

    @Override
    public Optional<FundHold> findForUpdate(UUID transferId) {
        return jdbc.sql("select " + COLUMNS + " from fund_hold where transfer_id = :id for update")
                .param("id", transferId).query(JdbcHoldRepository::map).optional();
    }

    @Override
    public void saveResolution(FundHold h) {
        int updated = jdbc.sql("""
                update fund_hold set status = :status, resolved_at = :resolved
                 where transfer_id = :id and status = 'HELD'""")
                .param("status", h.status().name()).param("resolved", utc(h.resolvedAt()))
                .param("id", h.transferId()).update();
        if (updated != 1) {
            throw new IllegalStateException("The hold of " + h.transferId() + " was not HELD when resolving it");
        }
    }

    @Override
    public List<UUID> findExpired(Instant now, int limit) {
        return jdbc.sql("select transfer_id from fund_hold where status = 'HELD' and expires_at <= :now "
                + "order by expires_at limit :limit").param("now", utc(now)).param("limit", limit)
                .query(UUID.class).list();
    }

    private static FundHold map(ResultSet rs, int row) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        OffsetDateTime resolved = rs.getObject("resolved_at", OffsetDateTime.class);
        return FundHold.restore(rs.getObject("transfer_id", UUID.class),
                new AccountId(rs.getObject("account_id", UUID.class)),
                new AccountId(rs.getObject("to_account_id", UUID.class)), rs.getObject("initiated_by", UUID.class),
                new Money(rs.getBigDecimal("amount"), currency), HoldStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                resolved == null ? null : resolved.toInstant());
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
