package com.nextbank.account.domain;

public class SameAccountTransferException extends RuntimeException {
    public SameAccountTransferException(AccountId id) {
        super("Source and destination are the same account: " + id);
    }
}
