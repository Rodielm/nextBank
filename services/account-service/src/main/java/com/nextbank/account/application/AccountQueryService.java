package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.LedgerQueryRepository;
import com.nextbank.account.application.security.AccountAccess;
import com.nextbank.account.application.security.Audit;
import com.nextbank.account.application.security.Caller;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.Role;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import java.util.List;
import java.util.UUID;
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

    /**
     * The accounts of a customer. A customer lists THEIR OWN (the {@code customerId} is optional and, when given,
     * must be theirs: asking for someone else's is refused, never answered with an empty list that could be probed).
     * An operator must say whose accounts they want, so there is no unbounded "all accounts" listing.
     */
    public AccountPage list(Caller caller, UUID customerId, AccountId after, Integer limit) {
        int effective = limit == null ? DEFAULT_LIMIT : limit;
        if (effective < 1 || effective > MAX_LIMIT) {
            throw new InvalidPageRequestException("limit must be between 1 and " + MAX_LIMIT);
        }
        UUID owner;
        if (caller.has(Role.ADMIN)) {
            if (customerId == null) {
                throw new InvalidPageRequestException("customerId is required for operators");
            }
            owner = customerId;
        } else if (caller.has(Role.CUSTOMER)) {
            if (customerId != null && !customerId.equals(caller.subject())) {
                Audit.denied(caller, "account.list", "customer=" + customerId);
                throw new ForbiddenException("Customers can only list their own accounts");
            }
            owner = caller.subject();
        } else {
            Audit.denied(caller, "account.list", "customer=" + customerId);
            throw new ForbiddenException("This operation requires the CUSTOMER or ADMIN role");
        }
        List<Account> rows = accounts.findByCustomer(new CustomerId(owner), after, effective + 1);
        boolean more = rows.size() > effective;
        List<Account> items = rows.stream().limit(effective).toList();
        return new AccountPage(items, more ? items.get(items.size() - 1).id() : null);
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
