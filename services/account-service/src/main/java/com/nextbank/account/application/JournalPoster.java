package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.JournalRepository;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.InvalidJournalException;
import com.nextbank.account.domain.JournalTransaction;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.LedgerEntry;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single place where money moves. It runs inside the caller's transaction (MANDATORY) so that locking,
 * the idempotency check, balance updates and the journal append are ONE atomic unit.
 *
 * <p>Order matters: (1) lock every account in ascending id order, which prevents deadlocks between opposing
 * transfers; (2) only then check the idempotency reference, so a concurrent duplicate waits for the winner
 * and sees its result instead of racing it; (3) apply the balance rules; (4) append the journal.
 */
@Component
class JournalPoster {

    private final AccountRepository accounts;
    private final JournalRepository journal;
    private final Clock clock;

    JournalPoster(AccountRepository accounts, JournalRepository journal, Clock clock) {
        this.accounts = accounts;
        this.journal = journal;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    PostingResult post(UUID reference, JournalType type, java.util.Currency currency, List<Movement> movements) {
        Set<AccountId> distinct = new HashSet<>();
        for (Movement m : movements) {
            if (!distinct.add(m.accountId())) {
                throw new InvalidJournalException("Account " + m.accountId() + " appears twice in one journal");
            }
        }

        Map<AccountId, Account> locked = new HashMap<>();
        List<Movement> ordered = movements.stream()
                .sorted(Comparator.comparing(m -> m.accountId().value())).toList();
        for (Movement m : ordered) {
            Account account = accounts.findByIdForUpdate(m.accountId())
                    .orElseThrow(() -> new AccountNotFoundException(m.accountId()));
            if (!type.allows(account.kind())) {
                throw new InvalidJournalException(type + " cannot involve a " + account.kind() + " account");
            }
            locked.put(m.accountId(), account);
        }

        var existing = journal.findByReference(reference);
        if (existing.isPresent()) {
            if (!sameContent(existing.get(), type, movements)) {
                throw new ReferenceConflictException(reference);
            }
            return new PostingResult(existing.get(), true);
        }

        JournalTransaction tx = JournalTransaction.of(reference, type, currency, clock.instant(),
                movements.stream().map(m -> LedgerEntry.of(m.accountId(), m.amount())).toList());
        for (Movement m : ordered) {
            Account account = locked.get(m.accountId());
            account.apply(m.amount());
            accounts.save(account);
        }
        journal.append(tx);
        return new PostingResult(tx, false);
    }

    private static boolean sameContent(JournalTransaction tx, JournalType type, List<Movement> movements) {
        Set<Movement> stored = new HashSet<>();
        tx.entries().forEach(e -> stored.add(new Movement(e.accountId(), e.amount())));
        return tx.type() == type && stored.equals(new HashSet<>(movements));
    }
}
