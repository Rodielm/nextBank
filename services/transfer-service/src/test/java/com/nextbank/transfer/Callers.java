package com.nextbank.transfer;

import com.nextbank.transfer.application.security.Caller;
import java.util.UUID;

/** Ready-made callers for tests that exercise the use cases directly. */
final class Callers {

    private Callers() {}

    static Caller customer(UUID subject) {
        return Caller.customer(subject);
    }

    static Caller anyCustomer() {
        return Caller.customer(UUID.randomUUID());
    }

    static Caller admin() {
        return Caller.admin(UUID.randomUUID());
    }
}
