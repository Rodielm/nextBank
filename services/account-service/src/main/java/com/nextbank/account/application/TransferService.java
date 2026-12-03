package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.JournalRepository;
import com.nextbank.account.application.security.Audit;
import com.nextbank.account.application.security.Caller;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.NotAccountOwnerException;
import com.nextbank.account.application.security.Role;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import com.nextbank.account.domain.SameAccountTransferException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves money between two customer accounts of this ledger as ONE local ACID transaction (ADR-0004):
 * debit, credit, both balances and the journal commit or roll back together. {@code transferId} is the
 * idempotency key, owned by the Transfer context: re-executing it returns the original result.
 *
 * <p>Authorisation, in two layers. The CALLER must be a trusted service (the Transfer Service, authenticated with
 * client credentials). The INITIATOR is the end user on whose behalf it acts, and the ledger decides, on its own
 * data, that the initiator owns the source account. The ledger never trusts another service to have checked that.
 */
@Service
@Transactional
public class TransferService {

    private final JournalPoster poster;
    private final AccountRepository accounts;
    private final JournalRepository journal;
    private final CustomerBlockService blocks;

    public TransferService(JournalPoster poster, AccountRepository accounts, JournalRepository journal,
            CustomerBlockService blocks) {
        this.poster = poster;
        this.accounts = accounts;
        this.journal = journal;
        this.blocks = blocks;
    }

    public PostingResult transfer(Caller caller, UUID transferId, AccountId from, AccountId to, Money amount,
            UUID initiatedBy) {
        try {
            caller.require(Role.LEDGER_CLIENT);
        } catch (ForbiddenException e) {
            Audit.denied(caller, "ledger.transfer", transferId.toString());
            throw e;
        }
        Objects.requireNonNull(initiatedBy, "initiatedBy");
        // Projection, not entity: a plain entity read here would leave a possibly stale copy in the persistence
        // context that the later SELECT ... FOR UPDATE would then collide with (see findOwner).
        boolean owner = accounts.findOwner(from).map(c -> c.value().equals(initiatedBy)).orElse(false);
        if (!owner) {
            Audit.denied(caller, "ledger.transfer", transferId + " source=" + from + " initiatedBy=" + initiatedBy);
            throw new NotAccountOwnerException(from); // identical for "not yours" and "does not exist"
        }

        // A retry of a transfer that already happened must replay, not fail: the block only stops NEW money moving.
        if (journal.findByReference(transferId).isEmpty()) {
            blocks.requireNotBlocked(new com.nextbank.account.domain.CustomerId(initiatedBy));
        }
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        if (from.equals(to)) {
            throw new SameAccountTransferException(from);
        }
        PostingResult result = poster.post(transferId, JournalType.TRANSFER, amount.currency(),
                List.of(new Movement(from, amount.negate()), new Movement(to, amount)));
        Audit.allowed(caller, "ledger.transfer", transferId + " initiatedBy=" + initiatedBy
                + (result.replayed() ? " replay" : ""));
        return result;
    }
}
