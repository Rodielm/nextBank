package com.nextbank.account.application.security;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Who is calling a use case, independent of how they authenticated. The inbound adapter builds it from a
 * validated token; the use cases enforce every authorisation rule against it, so the rules live in one place
 * and cannot be skipped by adding another entry point.
 */
public record Caller(UUID subject, Set<Role> roles) {

    public Caller {
        Objects.requireNonNull(subject, "subject");
        roles = Set.copyOf(Objects.requireNonNull(roles, "roles"));
    }

    public static Caller customer(UUID subject) {
        return new Caller(subject, Set.of(Role.CUSTOMER));
    }

    public static Caller admin(UUID subject) {
        return new Caller(subject, Set.of(Role.ADMIN));
    }

    public static Caller ledgerClient(UUID subject) {
        return new Caller(subject, Set.of(Role.LEDGER_CLIENT));
    }

    public boolean has(Role role) {
        return roles.contains(role);
    }

    /** @throws ForbiddenException unless the caller holds the role */
    public void require(Role role) {
        if (!has(role)) {
            throw new ForbiddenException("This operation requires the " + role + " role");
        }
    }
}
