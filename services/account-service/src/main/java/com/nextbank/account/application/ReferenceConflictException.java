package com.nextbank.account.application;

import java.util.UUID;

/** The same business reference was reused with different content: a client error, not a replay. */
public class ReferenceConflictException extends RuntimeException {
    public ReferenceConflictException(UUID reference) {
        super("Reference " + reference + " was already used for a different operation");
    }
}
