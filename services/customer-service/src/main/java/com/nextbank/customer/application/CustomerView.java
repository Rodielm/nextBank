package com.nextbank.customer.application;

import com.nextbank.customer.domain.Customer;
import com.nextbank.customer.domain.CustomerStatus;
import java.time.Instant;
import java.util.UUID;

/** What the use cases hand to the inbound adapter, so it never touches the domain object. */
public record CustomerView(UUID id, String fullName, String email, CustomerStatus status, Instant createdAt,
        Instant updatedAt) {

    static CustomerView of(Customer c) {
        return new CustomerView(c.id(), c.fullName(), c.email(), c.status(), c.createdAt(), c.updatedAt());
    }
}
