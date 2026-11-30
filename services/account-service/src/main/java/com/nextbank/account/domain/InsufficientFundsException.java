package com.nextbank.account.domain;

public class InsufficientFundsException extends RuntimeException {
    public InsufficientFundsException(AccountId id, Money balance, Money requested) {
        super("Account " + id + " has " + balance + ", cannot apply " + requested);
    }
}
