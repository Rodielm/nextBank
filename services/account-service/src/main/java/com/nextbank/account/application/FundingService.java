package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.JournalRepository;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.AccountKind;
import com.nextbank.account.domain.JournalTransaction;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.LedgerEntry;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import java.time.Clock;
import java.util.Comparator;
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

    public record FundingResult(JournalTransaction transaction, boolean replayed) {}

    private final AccountRepository accounts;
    private final JournalRepository journal;
    private final Clock clock;

    public FundingService(AccountRepository accounts, JournalRepository journal, Clock clock) {
        this.accounts = accounts;
        this.journal = journal;
        this.clock = clock;
    }

    public FundingResult fund(UUID reference, AccountId targetId, Money amount) {
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        AccountId fundingId = accounts.findFundingAccountId(amount.currency())
                .orElseThrow(() -> new UnsupportedCurrencyException(amount.currency()));

        // Lock both rows in a deterministic order (ascending id) so concurrent operations cannot deadlock.
        List<AccountId> ordered = List.of(targetId, fundingId).stream()
                .sorted(Comparator.comparing(AccountId::value)).toList();
        Account target = null;
        Account funding = null;
        for (AccountId id : ordered) {
            Account locked = accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id));
            if (id.equals(targetId)) {
                target = locked;
            } else {
                funding = locked;
            }
        }
        if (target.kind() != AccountKind.CUSTOMER) {
            throw new IllegalArgumentException("Only customer accounts can be funded");
        }

        // The idempotency check happens AFTER taking the locks, so a concurrent duplicate waits for the
        // winner and then observes its journal entry instead of racing it.
        var existing = journal.findByReference(reference);
        if (existing.isPresent()) {
            if (!matches(existing.get(), targetId, amount)) {
                throw new ReferenceConflictException(reference);
            }
            return new FundingResult(existing.get(), true);
        }

        JournalTransaction tx = JournalTransaction.of(reference, JournalType.FUNDING, amount.currency(),
                clock.instant(), List.of(LedgerEntry.of(targetId, amount), LedgerEntry.of(fundingId, amount.negate())));
        target.apply(amount);
        funding.apply(amount.negate());
        accounts.save(target);
        accounts.save(funding);
        journal.append(tx);
        return new FundingResult(tx, false);
    }

    private static boolean matches(JournalTransaction tx, AccountId targetId, Money amount) {
        return tx.type() == JournalType.FUNDING && tx.entries().stream()
                .anyMatch(e -> e.accountId().equals(targetId) && e.amount().equals(amount));
    }
}
