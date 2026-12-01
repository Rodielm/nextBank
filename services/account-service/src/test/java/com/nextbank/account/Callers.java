package com.nextbank.account;

import com.nextbank.account.application.security.Caller;
import java.util.UUID;

/** Ready-made callers for tests that exercise the use cases directly. */
final class Callers {

    static final Caller ADMIN = Caller.admin(UUID.randomUUID());
    static final Caller LEDGER = Caller.ledgerClient(UUID.randomUUID());

    private Callers() {}

    static Caller customer(UUID subject) {
        return Caller.customer(subject);
    }
}
