package com.nextbank.account.domain;

import java.util.Objects;
import java.util.UUID;

/** Reference to a customer owned by the Customer context. Only the identifier crosses the boundary. */
public record CustomerId(UUID value) {
    public CustomerId {
        Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
