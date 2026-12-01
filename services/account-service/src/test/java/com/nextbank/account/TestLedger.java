package com.nextbank.account;

import com.nextbank.account.application.PostingResult;
import com.nextbank.account.application.TransferService;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.Money;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Executes a ledger transfer the way the Transfer Service does: as a service caller, on behalf of the owner of the
 * source account (looked up directly so the existing financial tests keep exercising the money rules).
 */
final class TestLedger {

    private TestLedger() {}

    static PostingResult transfer(TransferService service, JdbcTemplate jdbc, UUID reference, AccountId from,
            AccountId to, Money amount) {
        List<UUID> owner = jdbc.queryForList("select customer_id from account where id = ?", UUID.class, from.value());
        UUID initiator = owner.isEmpty() || owner.getFirst() == null ? UUID.randomUUID() : owner.getFirst();
        return service.transfer(Callers.LEDGER, reference, from, to, amount, initiator);
    }
}
