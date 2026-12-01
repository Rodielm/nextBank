package com.nextbank.account.adapter.out.persistence;

import com.nextbank.account.application.port.AccountRepository;
import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.AccountKind;
import com.nextbank.account.domain.AccountStatus;
import com.nextbank.account.domain.CustomerId;
import com.nextbank.account.domain.Money;
import java.util.Currency;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class AccountPersistenceAdapter implements AccountRepository {

    private final AccountJpaRepository jpa;

    AccountPersistenceAdapter(AccountJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public void save(Account account) {
        // Reuse the managed entity when it exists so Hibernate keeps its @Version; otherwise insert.
        AccountJpaEntity entity = jpa.findById(account.id().value()).orElseGet(AccountJpaEntity::new);
        entity.id = account.id().value();
        entity.customerId = account.customerId() == null ? null : account.customerId().value();
        entity.kind = account.kind().name();
        entity.currency = account.currency().getCurrencyCode();
        entity.status = account.status().name();
        entity.balance = account.balance().amount();
        entity.reserved = account.reserved().amount();
        entity.openedAt = account.openedAt();
        jpa.save(entity);
    }

    @Override
    public Optional<Account> findById(AccountId id) {
        return jpa.findById(id.value()).map(AccountPersistenceAdapter::toDomain);
    }

    @Override
    public Optional<Account> findByIdForUpdate(AccountId id) {
        return jpa.findByIdForUpdate(id.value()).map(AccountPersistenceAdapter::toDomain);
    }

    @Override
    public Optional<AccountId> findFundingAccountId(Currency currency) {
        return jpa.findIdByKindAndCurrency(AccountKind.FUNDING.name(), currency.getCurrencyCode())
                .map(AccountId::new);
    }

    @Override
    public Optional<CustomerId> findOwner(AccountId id) {
        return jpa.findOwnerId(id.value()).map(CustomerId::new);
    }

    @Override
    public List<Account> findByCustomer(CustomerId customer, AccountId after, int limit) {
        var page = PageRequest.of(0, limit);
        var rows = after == null ? jpa.findByCustomerIdOrderById(customer.value(), page)
                : jpa.findByCustomerIdAndIdGreaterThanOrderById(customer.value(), after.value(), page);
        return rows.stream().map(AccountPersistenceAdapter::toDomain).toList();
    }

    private static Account toDomain(AccountJpaEntity e) {
        Currency currency = Currency.getInstance(e.currency);
        return Account.restore(new AccountId(e.id), e.customerId == null ? null : new CustomerId(e.customerId),
                AccountKind.valueOf(e.kind), currency, AccountStatus.valueOf(e.status),
                new Money(e.balance, currency), new Money(e.reserved, currency), e.openedAt);
    }
}
