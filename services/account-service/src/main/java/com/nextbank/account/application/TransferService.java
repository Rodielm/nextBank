package com.nextbank.account.application;

import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import com.nextbank.account.domain.SameAccountTransferException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves money between two customer accounts of this ledger as ONE local ACID transaction (ADR-0004):
 * debit, credit, both balances and the journal commit or roll back together. {@code transferId} is the
 * idempotency key, owned by the Transfer context: re-executing it returns the original result.
 *
 * <p>Ownership of the source account is NOT checked here yet; it arrives with the security phase.
 */
@Service
@Transactional
public class TransferService {

    private final JournalPoster poster;

    public TransferService(JournalPoster poster) {
        this.poster = poster;
    }

    public PostingResult transfer(UUID transferId, AccountId from, AccountId to, Money amount) {
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        if (from.equals(to)) {
            throw new SameAccountTransferException(from);
        }
        return poster.post(transferId, JournalType.TRANSFER, amount.currency(),
                List.of(new Movement(from, amount.negate()), new Movement(to, amount)));
    }
}
