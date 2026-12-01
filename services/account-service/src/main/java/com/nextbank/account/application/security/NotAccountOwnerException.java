package com.nextbank.account.application.security;

import com.nextbank.account.domain.AccountId;

/**
 * The initiator does not own the source account. It is ALSO raised when the account does not exist, so that the
 * answer never reveals whether an account exists to someone who does not own it.
 */
public class NotAccountOwnerException extends RuntimeException {
    public NotAccountOwnerException(AccountId id) {
        super("The initiator does not own the source account " + id);
    }
}
