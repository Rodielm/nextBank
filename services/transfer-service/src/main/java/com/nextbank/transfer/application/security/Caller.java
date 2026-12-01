package com.nextbank.transfer.application.security;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Who is calling a use case, independent of how they authenticated. Built by the inbound adapter from a validated token. */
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

    public boolean has(Role role) {
        return roles.contains(role);
    }

    public void require(Role role) {
        if (!has(role)) {
            throw new ForbiddenException("This operation requires the " + role + " role");
        }
    }
}
