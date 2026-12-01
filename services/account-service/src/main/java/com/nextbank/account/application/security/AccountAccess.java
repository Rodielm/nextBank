package com.nextbank.account.application.security;

import com.nextbank.account.application.AccountNotFoundException;
import com.nextbank.account.domain.Account;

/**
 * Object-level authorisation (the defence against BOLA / IDOR): an account is visible to its owner and to an
 * admin. For anyone else it behaves exactly as if it did not exist (404, not 403), so account ids cannot be
 * enumerated.
 */
public final class AccountAccess {

    private AccountAccess() {}

    public static boolean canSee(Caller caller, Account account) {
        if (caller.has(Role.ADMIN)) {
            return true;
        }
        return caller.has(Role.CUSTOMER) && account.customerId() != null
                && account.customerId().value().equals(caller.subject());
    }

    /** @throws AccountNotFoundException when the caller may not see the account */
    public static Account requireVisible(Caller caller, Account account) {
        if (!canSee(caller, account)) {
            Audit.denied(caller, "account.access", account.id().toString());
            throw new AccountNotFoundException(account.id());
        }
        return account;
    }
}
