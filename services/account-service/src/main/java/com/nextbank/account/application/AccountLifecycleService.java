package com.nextbank.account.application;

import com.nextbank.account.application.event.AccountOpened;
import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.EventPublisher;
import com.nextbank.account.application.security.AccountAccess;
import com.nextbank.account.application.security.Audit;
import com.nextbank.account.application.security.Caller;
import com.nextbank.account.application.security.ForbiddenException;
import com.nextbank.account.application.security.Role;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import java.time.Clock;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use cases for the account lifecycle. Each public method is one local ACID transaction. */
@Service
@Transactional
public class AccountLifecycleService {

    private final AccountRepository accounts;
    private final EventPublisher events;
    private final CustomerBlockService blocks;
    private final Clock clock;
    private final Set<Currency> supportedCurrencies;

    public AccountLifecycleService(AccountRepository accounts, EventPublisher events, CustomerBlockService blocks, Clock clock,
            @Value("${nextbank.account.supported-currencies:EUR}") List<String> supportedCurrencies) {
        this.accounts = accounts;
        this.events = events;
        this.blocks = blocks;
        this.clock = clock;
        this.supportedCurrencies = supportedCurrencies.stream().map(Currency::getInstance)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** An admin may open an account for anyone; a customer only for themselves. */
    public Account open(Caller caller, CustomerId customerId, Currency currency) {
        boolean allowed = caller.has(Role.ADMIN)
                || (caller.has(Role.CUSTOMER) && caller.subject().equals(customerId.value()));
        if (!allowed) {
            Audit.denied(caller, "account.open", "customer:" + customerId);
            throw new ForbiddenException("You may only open accounts for yourself");
        }
        blocks.requireNotBlocked(customerId);
        if (!supportedCurrencies.contains(currency)) {
            throw new UnsupportedCurrencyException(currency);
        }
        Account account = Account.open(AccountId.newId(), customerId, currency, clock.instant());
        accounts.save(account);
        // same transaction as the insert: the event exists if and only if the account does
        events.publish(new AccountOpened(UUID.randomUUID(), account.openedAt(), MDC.get("correlationId"),
                account.id().value(), customerId.value(), currency.getCurrencyCode()));
        Audit.allowed(caller, "account.open", account.id().toString());
        return account;
    }

    public Account freeze(Caller caller, AccountId id) {
        return change(caller, "account.freeze", id, Account::freeze);
    }

    public Account unfreeze(Caller caller, AccountId id) {
        return change(caller, "account.unfreeze", id, Account::unfreeze);
    }

    public Account close(Caller caller, AccountId id) {
        return change(caller, "account.close", id, Account::close);
    }

    /** Owner or admin; anyone else gets "not found" exactly as for an account that does not exist. */
    @Transactional(readOnly = true)
    public Account get(Caller caller, AccountId id) {
        Account account = accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
        return AccountAccess.requireVisible(caller, account);
    }

    /** State-changing administrative operations: admin only. */
    private Account change(Caller caller, String action, AccountId id, java.util.function.Consumer<Account> change) {
        try {
            caller.require(Role.ADMIN);
        } catch (ForbiddenException e) {
            Audit.denied(caller, action, id.toString());
            throw e;
        }
        Account account = accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id));
        change.accept(account);
        accounts.save(account);
        Audit.allowed(caller, action, id.toString());
        return account;
    }
}
