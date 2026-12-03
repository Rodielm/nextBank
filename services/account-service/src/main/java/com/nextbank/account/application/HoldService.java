package com.nextbank.account.application;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.HoldRepository;
import com.nextbank.account.application.port.JournalRepository;
import com.nextbank.account.application.security.Audit;
import com.nextbank.account.application.security.Caller;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.NotAccountOwnerException;
import com.nextbank.account.application.security.Role;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.FundHold;
import com.nextbank.account.domain.HoldStatus;
import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.Money;
import com.nextbank.account.domain.NonPositiveAmountException;
import com.nextbank.account.domain.SameAccountTransferException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fund holds (ADR-0013): reserve, settle and release money for a transfer that waits for a risk decision.
 * Every command is idempotent by {@code transferId}, so the orchestrator can retry any step after a timeout or
 * a crash without moving money twice.
 *
 * <p>Lock order, always: the two accounts in ascending id order, THEN the hold row. Direct transfers lock the
 * accounts in the same order, so holds and transfers cannot deadlock each other. The hold row is only known after
 * an unlocked read, which is safe: its account ids never change.
 */
@Service
@Transactional
public class HoldService {

    private final AccountRepository accounts;
    private final HoldRepository holds;
    private final JournalRepository journal;
    private final JournalPoster poster;
    private final CustomerBlockService blocks;
    private final Clock clock;
    private final Duration ttl;

    public HoldService(AccountRepository accounts, HoldRepository holds, JournalRepository journal, JournalPoster poster, CustomerBlockService blocks, Clock clock,
            @Value("${nextbank.account.hold.ttl:15m}") Duration ttl) {
        this.accounts = accounts;
        this.holds = holds;
        this.journal = journal;
        this.poster = poster;
        this.blocks = blocks;
        this.clock = clock;
        this.ttl = ttl;
    }

    public HoldResult reserve(Caller caller, UUID transferId, AccountId from, AccountId to, Money amount,
            UUID initiatedBy) {
        requireLedgerClient(caller, "ledger.reserve", transferId);
        Objects.requireNonNull(initiatedBy, "initiatedBy");
        boolean owner = accounts.findOwner(from).map(c -> c.value().equals(initiatedBy)).orElse(false);
        if (!owner) {
            Audit.denied(caller, "ledger.reserve", transferId + " source=" + from + " initiatedBy=" + initiatedBy);
            throw new NotAccountOwnerException(from); // identical for "not yours" and "does not exist"
        }
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        if (from.equals(to)) {
            throw new SameAccountTransferException(from);
        }
        List<Account> locked = lock(from, to);
        Account source = locked.stream().filter(a -> a.id().equals(from)).findFirst().orElseThrow();

        var existing = holds.find(transferId);
        if (existing.isPresent()) {
            if (!existing.get().sameRequest(from, to, initiatedBy, amount)) {
                throw new ReferenceConflictException(transferId);
            }
            return new HoldResult(existing.get(), true, ledgerTransactionOf(existing.get()));
        }
        // After the replay branch: a retry of a hold that already exists must still answer, whatever happened since.
        blocks.requireNotBlocked(new com.nextbank.account.domain.CustomerId(initiatedBy));
        Instant now = clock.instant();
        FundHold hold = FundHold.place(transferId, from, to, initiatedBy, amount, now, now.plus(ttl));
        source.reserve(amount); // OPEN account and enough AVAILABLE funds, else nothing is written
        accounts.save(source);
        if (!holds.insertIfAbsent(hold)) {
            throw new IllegalStateException("The hold of " + transferId + " appeared while its accounts were locked");
        }
        Audit.allowed(caller, "ledger.reserve", transferId + " initiatedBy=" + initiatedBy);
        return new HoldResult(hold, false, null);
    }

    /** Posts the journal and resolves the hold in ONE transaction. A failure leaves the hold HELD. */
    public HoldResult settle(Caller caller, UUID transferId) {
        requireLedgerClient(caller, "ledger.settle", transferId);
        FundHold probe = holds.find(transferId).orElseThrow(() -> new HoldNotFoundException(transferId));
        List<Account> locked = lock(probe.accountId(), probe.toAccountId());
        FundHold hold = holds.findForUpdate(transferId).orElseThrow(() -> new HoldNotFoundException(transferId));
        switch (hold.status()) {
            case SETTLED -> {
                return new HoldResult(hold, true, ledgerTransactionOf(hold));
            }
            case RELEASED -> throw new HoldNotActiveException(transferId, hold.status().name());
            case HELD -> { /* continue */ }
        }
        Instant now = clock.instant();
        if (hold.isExpired(now)) {
            throw new HoldExpiredException(transferId);
        }
        Account source = locked.stream().filter(a -> a.id().equals(hold.accountId())).findFirst().orElseThrow();
        source.release(hold.amount());
        accounts.save(source);
        PostingResult posted = poster.post(transferId, JournalType.TRANSFER, hold.amount().currency(),
                List.of(new Movement(hold.accountId(), hold.amount().negate()),
                        new Movement(hold.toAccountId(), hold.amount())));
        hold.settle(now);
        holds.saveResolution(hold);
        Audit.allowed(caller, "ledger.settle", transferId.toString());
        return new HoldResult(hold, false, posted.transaction().id());
    }

    /** Compensation. Idempotent; never fails for a business reason except releasing an already settled hold. */
    public HoldResult release(Caller caller, UUID transferId) {
        requireLedgerClient(caller, "ledger.release", transferId);
        HoldResult result = resolveRelease(transferId, false);
        Audit.allowed(caller, "ledger.release", transferId + (result.replayed() ? " replay" : ""));
        return result;
    }

    @Transactional(readOnly = true)
    public HoldResult get(Caller caller, UUID transferId) {
        requireLedgerClient(caller, "ledger.hold.read", transferId);
        FundHold hold = holds.find(transferId).orElseThrow(() -> new HoldNotFoundException(transferId));
        return new HoldResult(hold, true, ledgerTransactionOf(hold));
    }

    private UUID ledgerTransactionOf(FundHold hold) {
        return hold.status() == HoldStatus.SETTLED
                ? journal.findByReference(hold.transferId()).map(t -> t.id()).orElse(null) : null;
    }

    /**
     * Janitor entry point: releases ONE expired hold in its own transaction (no caller; a scheduled system task).
     * Skips quietly when someone else resolved it, or it is no longer expired, between the scan and the lock.
     */
    public boolean releaseIfExpired(UUID transferId) {
        return !resolveRelease(transferId, true).replayed();
    }

    public List<UUID> findExpired(int limit) {
        return holds.findExpired(clock.instant(), limit);
    }

    private HoldResult resolveRelease(UUID transferId, boolean onlyIfExpired) {
        FundHold probe = holds.find(transferId).orElseThrow(() -> new HoldNotFoundException(transferId));
        List<Account> locked = lock(probe.accountId(), probe.toAccountId());
        FundHold hold = holds.findForUpdate(transferId).orElseThrow(() -> new HoldNotFoundException(transferId));
        if (hold.status() == HoldStatus.RELEASED) {
            return new HoldResult(hold, true, null);
        }
        if (hold.status() == HoldStatus.SETTLED) {
            if (onlyIfExpired) {
                return new HoldResult(hold, true, null);
            }
            throw new HoldNotActiveException(transferId, hold.status().name());
        }
        Instant now = clock.instant();
        if (onlyIfExpired && !hold.isExpired(now)) {
            return new HoldResult(hold, true, null);
        }
        Account source = locked.stream().filter(a -> a.id().equals(hold.accountId())).findFirst().orElseThrow();
        source.release(hold.amount());
        accounts.save(source);
        hold.release(now);
        holds.saveResolution(hold);
        return new HoldResult(hold, false, null);
    }

    /** Locks both accounts in ascending id order (the order every money-moving path uses). */
    private List<Account> lock(AccountId a, AccountId b) {
        return Stream.of(a, b).sorted(Comparator.comparing(AccountId::value))
                .map(id -> accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id))).toList();
    }

    private static void requireLedgerClient(Caller caller, String action, UUID transferId) {
        try {
            caller.require(Role.LEDGER_CLIENT);
        } catch (ForbiddenException e) {
            Audit.denied(caller, action, transferId.toString());
            throw e;
        }
    }
}
