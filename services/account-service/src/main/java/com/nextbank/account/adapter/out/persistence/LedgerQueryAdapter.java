package com.nextbank.account.adapter.out.persistence;

import com.nextbank.account.application.EntryCursor;
import com.nextbank.account.application.EntryPage;
import com.nextbank.account.application.EntryView;
import com.nextbank.account.application.port.LedgerQueryRepository;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.Money;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class LedgerQueryAdapter implements LedgerQueryRepository {

    private static final String BASE = """
            select e.id, e.transaction_id, j.reference, j.type, j.currency, e.amount, e.created_at
              from ledger_entry e
              join journal_transaction j on j.id = e.transaction_id
             where e.account_id = :account
            """;
    private static final String AFTER = " and (e.created_at, e.id) < (:ts, :id) ";
    private static final String ORDER = " order by e.created_at desc, e.id desc limit :limit";

    private final JdbcClient jdbc;

    LedgerQueryAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public EntryPage findEntries(AccountId accountId, EntryCursor after, int limit) {
        String sql = BASE + (after == null ? "" : AFTER) + ORDER;
        var statement = jdbc.sql(sql).param("account", accountId.value()).param("limit", limit + 1);
        if (after != null) {
            statement = statement.param("ts", OffsetDateTime.ofInstant(after.createdAt(), ZoneOffset.UTC))
                    .param("id", after.entryId());
        }
        List<EntryView> rows = statement.query((rs, i) -> {
            Currency currency = Currency.getInstance(rs.getString("currency"));
            return new EntryView(rs.getObject("id", UUID.class), rs.getObject("transaction_id", UUID.class),
                    rs.getObject("reference", UUID.class), JournalType.valueOf(rs.getString("type")),
                    new Money(rs.getBigDecimal("amount"), currency),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant());
        }).list();

        // one extra row was requested only to learn whether another page exists
        boolean hasNext = rows.size() > limit;
        List<EntryView> items = hasNext ? rows.subList(0, limit) : rows;
        EntryCursor next = hasNext ? new EntryCursor(items.getLast().createdAt(), items.getLast().entryId()) : null;
        return new EntryPage(List.copyOf(items), next);
    }
}
