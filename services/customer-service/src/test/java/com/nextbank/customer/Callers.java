package com.nextbank.customer;

import com.nextbank.customer.application.security.Caller;
import java.util.UUID;

/** Ready-made callers for tests that exercise the use cases directly. */
final class Callers {

    static final Caller ADMIN = Caller.admin(UUID.randomUUID());

    private Callers() {}

    static Caller customer(UUID subject) {
        return Caller.customer(subject);
    }
}
