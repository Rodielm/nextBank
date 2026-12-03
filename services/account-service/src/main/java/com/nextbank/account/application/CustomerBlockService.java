package com.nextbank.account.application;

import com.nextbank.account.application.port.CustomerBlockRepository;
import com.nextbank.account.domain.CustomerId;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps the local view of blocked customers (ADR-0015) and answers "may this customer send money?".
 *
 * <p>The state arrives by events, so a block takes effect after the event is delivered, not instantly. An
 * operation already past its check when the event arrives may still complete; nothing here can prevent that
 * without a synchronous dependency on the customer service.
 */
@Service
public class CustomerBlockService {

    private static final Logger log = LoggerFactory.getLogger(CustomerBlockService.class);

    private final CustomerBlockRepository blocks;
    private final Clock clock;

    CustomerBlockService(CustomerBlockRepository blocks, Clock clock) {
        this.blocks = blocks;
        this.clock = clock;
    }

    /** Idempotent and order-tolerant: a stale or repeated event changes nothing. */
    @Transactional
    public void apply(UUID customerId, boolean blocked, Instant occurredAt) {
        boolean applied = blocks.record(customerId, blocked, occurredAt, clock.instant());
        log.info("customer {} {} (event at {}){}", customerId, blocked ? "BLOCKED" : "UNBLOCKED", occurredAt,
                applied ? "" : " ignored: stale or duplicate");
    }

    /** @throws CustomerBlockedException when the customer is blocked */
    @Transactional(readOnly = true)
    public void requireNotBlocked(CustomerId customer) {
        if (blocks.isBlocked(customer.value())) {
            throw new CustomerBlockedException();
        }
    }
}
