package com.nextbank.customer.domain;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A bank customer's profile. The id is the identity provider's subject (ADR-0011 decision 2, ADR-0012): the
 * customer service never mints identities, it records who the identity provider already vouches for.
 * Framework-free; every rule that makes a profile valid lives here.
 */
public final class Customer {

    static final int MAX_NAME = 120;
    static final int MAX_EMAIL = 254;
    // Deliberately simple: the real proof of an address is a delivered email, not a regex.
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final UUID id;
    private String fullName;
    private String email;
    private CustomerStatus status;
    private final Instant createdAt;
    private Instant updatedAt;

    private Customer(UUID id, String fullName, String email, CustomerStatus status, Instant createdAt,
            Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.fullName = normalizeName(fullName);
        this.email = normalizeEmail(email);
        this.status = Objects.requireNonNull(status, "status");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    }

    public static Customer register(UUID id, String fullName, String email, Instant now) {
        return new Customer(id, fullName, email, CustomerStatus.ACTIVE, now, now);
    }

    /** Rebuilds a stored customer; the stored values were validated when written. */
    public static Customer restore(UUID id, String fullName, String email, CustomerStatus status, Instant createdAt,
            Instant updatedAt) {
        return new Customer(id, fullName, email, status, createdAt, updatedAt);
    }

    /** Idempotent: submitting the same values again changes nothing and returns {@link Change#NONE}. */
    public Change updateProfile(String newName, String newEmail, Instant now) {
        if (status == CustomerStatus.BLOCKED) {
            throw new CustomerBlockedException();
        }
        String name = normalizeName(newName);
        String mail = normalizeEmail(newEmail);
        boolean emailChanged = !mail.equals(email);
        boolean nameChanged = !name.equals(fullName);
        if (!emailChanged && !nameChanged) {
            return Change.NONE;
        }
        this.fullName = name;
        this.email = mail;
        this.updatedAt = now;
        return emailChanged ? Change.EMAIL_CHANGED : Change.NAME_ONLY;
    }

    /** @return true if the state changed (blocking an already blocked customer is a no-op) */
    public boolean block(Instant now) {
        return transition(CustomerStatus.BLOCKED, now);
    }

    public boolean unblock(Instant now) {
        return transition(CustomerStatus.ACTIVE, now);
    }

    private boolean transition(CustomerStatus target, Instant now) {
        if (status == target) {
            return false;
        }
        status = target;
        updatedAt = now;
        return true;
    }

    public enum Change { NONE, NAME_ONLY, EMAIL_CHANGED }

    static String normalizeName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidCustomerException("The full name is required");
        }
        String name = raw.strip();
        if (name.length() > MAX_NAME) {
            throw new InvalidCustomerException("The full name is longer than " + MAX_NAME + " characters");
        }
        if (name.codePoints().anyMatch(Character::isISOControl)) {
            throw new InvalidCustomerException("The full name contains control characters");
        }
        return name;
    }

    static String normalizeEmail(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidCustomerException("The email address is required");
        }
        String mail = raw.strip().toLowerCase(Locale.ROOT);
        if (mail.length() > MAX_EMAIL || !EMAIL.matcher(mail).matches()) {
            throw new InvalidCustomerException("The email address is not valid");
        }
        return mail;
    }

    public UUID id() { return id; }
    public String fullName() { return fullName; }
    public String email() { return email; }
    public CustomerStatus status() { return status; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
}
