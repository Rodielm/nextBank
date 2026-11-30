package com.nextbank.transfer.domain;

import java.util.UUID;

public class SameAccountException extends RuntimeException {
    public SameAccountException(UUID account) {
        super("Source and destination are the same account: " + account);
    }
}
