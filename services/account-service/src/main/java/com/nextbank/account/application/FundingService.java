package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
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

    public PostingResult fund(UUID reference, AccountId targetId, Money amount) {
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        AccountId fundingId = accounts.findFundingAccountId(amount.currency())
                .orElseThrow(() -> new UnsupportedCurrencyException(amount.currency()));
        return poster.post(reference, JournalType.FUNDING, amount.currency(),
                List.of(new Movement(targetId, amount), new Movement(fundingId, amount.negate())));
    }
}
