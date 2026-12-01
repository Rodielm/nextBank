package com.nextbank.transfer.adapter.out.persistence;

import com.nextbank.transfer.application.ClaimedTransfer;
import com.nextbank.transfer.application.TransferCursor;
import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.SagaStep;
import com.nextbank.transfer.domain.Transfer;
import com.nextbank.transfer.domain.TransferStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Plain SQL on purpose (ADR-0009): the access pattern is a work queue (SKIP LOCKED, compare-and-set on a
 * lease token, ON CONFLICT DO NOTHING), which an ORM would only obscure. Each method is one atomic statement.
 */
@Repository
class JdbcTransferRepository implements TransferRepository {

    private static final String COLUMNS = """
            id, idempotency_key, initiated_by, request_fingerprint, from_account_id, to_account_id, amount, currency,
            status, failure_code, ledger_transaction_id, created_at, updated_at, saga_step, pending_failure""";

    private final JdbcClient jdbc;

    JdbcTransferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    @Override
    public boolean insertIfAbsent(Transfer t, Instant firstAttemptAt, String correlationId) {
        return jdbc.sql("""
                insert into transfer (id, idempotency_key, initiated_by, request_fingerprint, from_account_id, to_account_id,
                                      amount, currency, status, attempts, next_attempt_at, correlation_id,
                                      created_at, updated_at, saga_step)
                values (:id, :key, :initiator, :fp, :from, :to, :amount, :currency, 'PENDING', 0, :next, :corr, :created,
                        :created, :step)
                on conflict (initiated_by, idempotency_key) do nothing""")
                .param("id", t.id()).param("key", t.idempotencyKey()).param("initiator", t.initiatedBy())
                .param("fp", t.fingerprint())
                .param("from", t.fromAccountId()).param("to", t.toAccountId())
                .param("amount", t.amount().amount()).param("currency", t.amount().currency().getCurrencyCode())
                .param("next", utc(firstAttemptAt)).param("corr", correlationId).param("created", utc(t.createdAt()))
                .param("step", t.sagaStep() == null ? null : t.sagaStep().name()).update() == 1;
    }

    @Override
    public Optional<Transfer> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from transfer where id = :id").param("id", id)
                .query((rs, i) -> map(rs)).optional();
    }

    @Override
    public Optional<Transfer> findByIdempotencyKey(UUID initiatedBy, UUID key) {
        return jdbc.sql("select " + COLUMNS + " from transfer where initiated_by = :initiator and idempotency_key = :key")
                .param("initiator", initiatedBy).param("key", key)
                .query((rs, i) -> map(rs)).optional();
    }

    @Override
    public List<Transfer> findPage(UUID initiatedBy, TransferCursor after, int limit) {
        // (created_at, id) is a total order, so the keyset never skips or repeats a row even when times are equal
        return jdbc.sql("select " + COLUMNS + " " + """
                 from transfer
                 where (cast(:by as uuid) is null or initiated_by = :by)
                   and (cast(:ct as timestamptz) is null or (created_at, id) < (:ct, :cid))
                 order by created_at desc, id desc
                 limit :limit""")
                .param("by", initiatedBy, java.sql.Types.OTHER)
                .param("ct", after == null ? null : utc(after.createdAt()), java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("cid", after == null ? null : after.id(), java.sql.Types.OTHER)
                .param("limit", limit).query((rs, i) -> map(rs)).list();
    }

    @Override
    public List<ClaimedTransfer> claimDue(int max, Instant now, Duration lease) {
        // One atomic statement: pick due rows nobody holds, skipping rows other workers already locked, and
        // stamp each with its own lease token. A crashed worker's lease just expires; no cleanup job is needed.
        return jdbc.sql("""
                update transfer
                   set lock_token = gen_random_uuid(), locked_until = :until, attempts = attempts + 1,
                       updated_at = :now
                 where id in (select id from transfer
                               where status = 'PENDING' and next_attempt_at <= :now
                                 and (locked_until is null or locked_until <= :now)
                               order by next_attempt_at
                               limit :max
                               for update skip locked)
                returning""" + " " + COLUMNS + ", lock_token, attempts, correlation_id")
                .param("until", utc(now.plus(lease))).param("now", utc(now)).param("max", max)
                .query((rs, i) -> new ClaimedTransfer(map(rs), rs.getObject("lock_token", UUID.class),
                        rs.getInt("attempts"), rs.getString("correlation_id")))
                .list();
    }

    @Override
    public boolean recordCompleted(UUID id, UUID token, UUID ledgerTransactionId, Instant now) {
        return jdbc.sql("""
                update transfer set status = 'COMPLETED', ledger_transaction_id = :tx, lock_token = null,
                       locked_until = null, updated_at = :now
                 where id = :id and status = 'PENDING' and lock_token = :token""")
                .param("tx", ledgerTransactionId).param("now", utc(now)).param("id", id).param("token", token)
                .update() == 1;
    }

    @Override
    public boolean recordFailed(UUID id, UUID token, FailureCode code, Instant now) {
        return jdbc.sql("""
                update transfer set status = 'FAILED', failure_code = :code, lock_token = null,
                       locked_until = null, updated_at = :now
                 where id = :id and status = 'PENDING' and lock_token = :token""")
                .param("code", code.name()).param("now", utc(now)).param("id", id).param("token", token)
                .update() == 1;
    }

    @Override
    public boolean advanceStep(UUID id, UUID token, SagaStep from, SagaStep to, FailureCode pendingFailure, Instant now) {
        return jdbc.sql("""
                update transfer set saga_step = :to, pending_failure = :pending, updated_at = :now
                 where id = :id and status = 'PENDING' and lock_token = :token and saga_step = :from""")
                .param("to", to.name()).param("from", from.name())
                .param("pending", pendingFailure == null ? null : pendingFailure.name())
                .param("now", utc(now)).param("id", id).param("token", token).update() == 1;
    }

    @Override
    public boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, Instant now) {
        return jdbc.sql("""
                update transfer set next_attempt_at = :next, lock_token = null, locked_until = null,
                       updated_at = :now
                 where id = :id and status = 'PENDING' and lock_token = :token""")
                .param("next", utc(nextAttemptAt)).param("now", utc(now)).param("id", id).param("token", token)
                .update() == 1;
    }

    private static Transfer map(ResultSet rs) throws SQLException {
        String failure = rs.getString("failure_code");
        String step = rs.getString("saga_step");
        String pending = rs.getString("pending_failure");
        return Transfer.restore(rs.getObject("id", UUID.class), rs.getObject("idempotency_key", UUID.class),
                rs.getObject("initiated_by", UUID.class), rs.getString("request_fingerprint"), rs.getObject("from_account_id", UUID.class),
                rs.getObject("to_account_id", UUID.class),
                new Money(rs.getBigDecimal("amount"), Currency.getInstance(rs.getString("currency"))),
                TransferStatus.valueOf(rs.getString("status")), failure == null ? null : FailureCode.valueOf(failure),
                rs.getObject("ledger_transaction_id", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                step == null ? null : SagaStep.valueOf(step), pending == null ? null : FailureCode.valueOf(pending));
    }
}
