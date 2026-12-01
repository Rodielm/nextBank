package com.nextbank.account.application.port;

import com.nextbank.account.domain.Account;
import com.nextbank.account.domain.AccountId;
import com.nextbank.account.domain.CustomerId;
import java.util.Currency;
import java.util.List;
import java.util.Optional;

/** Outbound port: persistence of the Account aggregate. */
public interface AccountRepository {

    void save(Account account);

    Optional<Account> findById(AccountId id);

    /** Loads the account taking a row-level write lock held until the surrounding transaction ends. */
    Optional<Account> findByIdForUpdate(AccountId id);

    /**
     * Returns only the id of the FUNDING account. Deliberately does not load the entity: a plain read would
     * put a possibly stale copy in the persistence context, and the later locked read would then fail with a
     * version conflict whenever another transaction changed the row in between.
     */
    Optional<AccountId> findFundingAccountId(Currency currency);

    /**
     * The owner of an account, read as a projection (no entity is loaded). Empty when the account does not exist
     * or has no owner (the FUNDING account). Used to authorise before taking row locks.
     */
    Optional<CustomerId> findOwner(AccountId id);

    /** The accounts of one customer ordered by id, strictly after {@code after} (null = from the start). */
    List<Account> findByCustomer(CustomerId customer, AccountId after, int limit);
}
