package com.nextbank.customer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CustomerTest {

    static final Instant T0 = Instant.parse("2026-12-01T09:00:00Z");
    static final Instant T1 = T0.plusSeconds(60);

    private Customer alice() {
        return Customer.register(UUID.randomUUID(), "Alice Example", "alice@example.test", T0);
    }

    @Test
    void registersActiveWithNormalisedFields() {
        Customer c = Customer.register(UUID.randomUUID(), "  Alice Example ", "  Alice@Example.TEST ", T0);
        assertThat(c.fullName()).isEqualTo("Alice Example");
        assertThat(c.email()).isEqualTo("alice@example.test");
        assertThat(c.status()).isEqualTo(CustomerStatus.ACTIVE);
        assertThat(c.createdAt()).isEqualTo(T0).isEqualTo(c.updatedAt());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "no-at-sign", "a@b", "@x.test", "a b@x.test", "a@@x.test"})
    void rejectsInvalidEmail(String email) {
        assertThatThrownBy(() -> Customer.register(UUID.randomUUID(), "Alice", email, T0))
                .isInstanceOf(InvalidCustomerException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "Bad\u0000Name", "Tab\tName"})
    void rejectsInvalidName(String name) {
        assertThatThrownBy(() -> Customer.register(UUID.randomUUID(), name, "a@x.test", T0))
                .isInstanceOf(InvalidCustomerException.class);
    }

    @Test
    void rejectsOverlongFields() {
        assertThatThrownBy(() -> Customer.register(UUID.randomUUID(), "x".repeat(121), "a@x.test", T0))
                .isInstanceOf(InvalidCustomerException.class);
        assertThatThrownBy(() -> Customer.register(UUID.randomUUID(), "A", "a".repeat(250) + "@x.test", T0))
                .isInstanceOf(InvalidCustomerException.class);
    }

    @Test
    void sameValuesChangeNothing() {
        Customer c = alice();
        assertThat(c.updateProfile("Alice Example", "ALICE@example.test", T1)).isEqualTo(Customer.Change.NONE);
        assertThat(c.updatedAt()).isEqualTo(T0);
    }

    @Test
    void nameOnlyChangeIsDistinguishedFromEmailChange() {
        Customer c = alice();
        assertThat(c.updateProfile("Alice Smith", "alice@example.test", T1)).isEqualTo(Customer.Change.NAME_ONLY);
        assertThat(c.updatedAt()).isEqualTo(T1);
        assertThat(c.updateProfile("Alice Smith", "new@example.test", T1.plusSeconds(1)))
                .isEqualTo(Customer.Change.EMAIL_CHANGED);
    }

    @Test
    void blockedCustomerCannotChangeTheProfileButCanBeUnblocked() {
        Customer c = alice();
        assertThat(c.block(T1)).isTrue();
        assertThat(c.block(T1.plusSeconds(1))).as("already blocked").isFalse();
        assertThatThrownBy(() -> c.updateProfile("Other", "alice@example.test", T1))
                .isInstanceOf(CustomerBlockedException.class);
        assertThat(c.unblock(T1.plusSeconds(2))).isTrue();
        assertThat(c.updateProfile("Other", "alice@example.test", T1.plusSeconds(3))).isEqualTo(Customer.Change.NAME_ONLY);
    }

    @Test
    void failedUpdateLeavesTheProfileUntouched() {
        Customer c = alice();
        assertThatThrownBy(() -> c.updateProfile("Valid Name", "not-an-email", T1)).isInstanceOf(InvalidCustomerException.class);
        assertThat(c.fullName()).isEqualTo("Alice Example");
        assertThat(c.updatedAt()).isEqualTo(T0);
    }
}
