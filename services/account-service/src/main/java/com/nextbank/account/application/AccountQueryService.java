package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.LedgerQueryRepository;
import com.nextbank.account.application.security.AccountAccess;
import com.nextbank.account.application.security.Caller;
import com.nextbank.account.domain.AccountId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AccountQueryService {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    private final AccountRepository accounts;
    private final LedgerQueryRepository ledger;

    public AccountQueryService(AccountRepository accounts, LedgerQueryRepository ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    public EntryPage entries(Caller caller, AccountId accountId, EntryCursor after, Integer limit) {
        int effective = limit == null ? DEFAULT_LIMIT : limit;
        if (effective < 1 || effective > MAX_LIMIT) {
            throw new InvalidPageRequestException("limit must be between 1 and " + MAX_LIMIT);
        }
        var account = accounts.findById(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
        AccountAccess.requireVisible(caller, account);
        return ledger.findEntries(accountId, after, effective);
    }
}
