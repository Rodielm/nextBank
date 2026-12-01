package com.nextbank.notification.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AccountOwnerRepository {

    void upsert(UUID accountId, UUID customerId, Instant now);

    Optional<UUID> findCustomer(UUID accountId);
}
