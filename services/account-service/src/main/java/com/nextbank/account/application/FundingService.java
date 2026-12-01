package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.security.Audit;
import com.nextbank.account.application.security.Caller;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.Role;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Simulated funding: creates money in a customer account by crediting it and debiting the FUNDING
 * account, as one balanced journal transaction. Idempotent by {@code reference}.
 */
@Service
@Transactional
public class FundingService {

    private final AccountRepository accounts;
    private final JournalPoster poster;

    public FundingService(AccountRepository accounts, JournalPoster poster) {
        this.accounts = accounts;
        this.poster = poster;
    }

    /** Creating money is a privileged operation: admin only. */
    public PostingResult fund(Caller caller, UUID reference, AccountId targetId, Money amount) {
        try {
            caller.require(Role.ADMIN);
        } catch (ForbiddenException e) {
            Audit.denied(caller, "account.fund", targetId.toString());
            throw e;
        }
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        AccountId fundingId = accounts.findFundingAccountId(amount.currency())
                .orElseThrow(() -> new UnsupportedCurrencyException(amount.currency()));
        PostingResult result = poster.post(reference, JournalType.FUNDING, amount.currency(),
                List.of(new Movement(targetId, amount), new Movement(fundingId, amount.negate())));
        Audit.allowed(caller, "account.fund", targetId + " amount=" + amount + (result.replayed() ? " replay" : ""));
        return result;
    }
}
