package com.nextbank.account.application;

import com.nextbank.account.domain.AccountId;

public class AccountNotFoundException extends RuntimeException {
    public AccountNotFoundException(AccountId id) {
        super("Account not found: " + id);
    }
}
