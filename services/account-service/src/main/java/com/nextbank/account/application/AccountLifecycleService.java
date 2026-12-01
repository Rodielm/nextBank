package com.nextbank.account.application;

import com.nextbank.account.application.event.AccountOpened;
import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.application.port.EventPublisher;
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
    private final Clock clock;
    private final Set<Currency> supportedCurrencies;

    public AccountLifecycleService(AccountRepository accounts, EventPublisher events, Clock clock,
            @Value("${nextbank.account.supported-currencies:EUR}") List<String> supportedCurrencies) {
        this.accounts = accounts;
        this.events = events;
        this.clock = clock;
        this.supportedCurrencies = supportedCurrencies.stream().map(Currency::getInstance)
                .collect(Collectors.toUnmodifiableSet());
    }

    public Account open(CustomerId customerId, Currency currency) {
        if (!supportedCurrencies.contains(currency)) {
            throw new UnsupportedCurrencyException(currency);
        }
        Account account = Account.open(AccountId.newId(), customerId, currency, clock.instant());
        accounts.save(account);
        // same transaction as the insert: the event exists if and only if the account does
        events.publish(new AccountOpened(UUID.randomUUID(), account.openedAt(), MDC.get("correlationId"),
                account.id().value(), customerId.value(), currency.getCurrencyCode()));
        return account;
    }

    public Account freeze(AccountId id) {
        return change(id, Account::freeze);
    }

    public Account unfreeze(AccountId id) {
        return change(id, Account::unfreeze);
    }

    public Account close(AccountId id) {
        return change(id, Account::close);
    }

    @Transactional(readOnly = true)
    public Account get(AccountId id) {
        return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

    private Account change(AccountId id, java.util.function.Consumer<Account> action) {
        Account account = accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id));
        action.accept(account);
        accounts.save(account);
        return account;
    }
}
