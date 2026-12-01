package com.nextbank.risk.adapter.out.persistence;

import com.nextbank.risk.application.port.AssessmentRepository;
import com.nextbank.risk.domain.Assessment;
import com.nextbank.risk.domain.Decision;
import com.nextbank.risk.domain.Money;
import com.nextbank.risk.domain.ReasonCode;
import com.nextbank.risk.domain.Verdict;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAssessmentRepository implements AssessmentRepository {

    private final JdbcClient jdbc;

    JdbcAssessmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lockInitiator(UUID initiatedBy) {
        // Transaction-scoped advisory lock: released at commit/rollback, no cleanup, works across replicas.
        // hashtextextended gives 64 bits, so unrelated initiators practically never share a lock key.
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))").param("key", initiatedBy.toString())
                .query().singleValue();
    }

    @Override
    public Optional<Assessment> find(UUID transferId) {
        return jdbc.sql("""
                select transfer_id, initiated_by, from_account_id, to_account_id, amount, currency, decision,
                       reason_code, assessed_at
                  from risk_assessment where transfer_id = :id""").param("id", transferId)
                .query(JdbcAssessmentRepository::map).optional();
    }

    @Override
    public void insert(Assessment a) {
        jdbc.sql("""
                insert into risk_assessment (transfer_id, initiated_by, from_account_id, to_account_id, amount, currency,
                                             decision, reason_code, assessed_at)
                values (:id, :by, :from, :to, :amount, :currency, :decision, :reason, :at)""")
                .param("id", a.transferId()).param("by", a.initiatedBy()).param("from", a.fromAccountId())
                .param("to", a.toAccountId()).param("amount", a.amount().amount())
                .param("currency", a.amount().currency().getCurrencyCode()).param("decision", a.verdict().decision().name())
                .param("reason", a.verdict().reason() == null ? null : a.verdict().reason().name())
                .param("at", utc(a.assessedAt())).update();
    }

    @Override
    public int countApprovedSince(UUID initiatedBy, Instant since) {
        return jdbc.sql("select count(*) from risk_assessment where initiated_by = :by and decision = 'APPROVED' "
                + "and assessed_at > :since").param("by", initiatedBy).param("since", utc(since))
                .query(Integer.class).single();
    }

    @Override
    public Money sumApprovedSince(UUID initiatedBy, Instant since, Currency currency) {
        BigDecimal sum = jdbc.sql("select coalesce(sum(amount), 0) from risk_assessment where initiated_by = :by "
                + "and decision = 'APPROVED' and currency = :cur and assessed_at > :since")
                .param("by", initiatedBy).param("cur", currency.getCurrencyCode()).param("since", utc(since))
                .query(BigDecimal.class).single();
        return new Money(sum, currency);
    }

    private static Assessment map(ResultSet rs, int row) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        String reason = rs.getString("reason_code");
        return new Assessment(rs.getObject("transfer_id", UUID.class), rs.getObject("initiated_by", UUID.class),
                rs.getObject("from_account_id", UUID.class), rs.getObject("to_account_id", UUID.class),
                new Money(rs.getBigDecimal("amount"), currency),
                new Verdict(Decision.valueOf(rs.getString("decision")), reason == null ? null : ReasonCode.valueOf(reason)),
                rs.getObject("assessed_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
