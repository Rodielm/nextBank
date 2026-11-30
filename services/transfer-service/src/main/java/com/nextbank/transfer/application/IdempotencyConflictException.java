package com.nextbank.transfer.application;

import java.util.UUID;

public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException(UUID key) {
        super("Idempotency-Key " + key + " was already used for a different request");
    }
}
