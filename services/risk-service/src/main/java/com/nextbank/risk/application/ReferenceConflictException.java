package com.nextbank.risk.application;

import java.util.UUID;

/** The same transferId was submitted again with different content. */
public class ReferenceConflictException extends RuntimeException {
    public ReferenceConflictException(UUID transferId) {
        super("Transfer " + transferId + " was already assessed with different details");
    }
}
