package com.nextbank.customer.application.port;

import com.nextbank.customer.application.event.CustomerEvent;

/**
 * Outbound port for domain events. The implementation MUST join the caller's transaction: the event is
 * stored with the business change and only forwarded to the broker later (transactional outbox).
 */
public interface EventPublisher {

    void publish(CustomerEvent event);
}
