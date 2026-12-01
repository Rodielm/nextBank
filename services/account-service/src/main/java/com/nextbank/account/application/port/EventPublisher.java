package com.nextbank.account.application.port;

import com.nextbank.account.application.event.AccountEvent;

/**
 * Outbound port for domain events. The implementation MUST join the caller's transaction: the event is
 * stored with the business change and only forwarded to the broker later (transactional outbox).
 */
public interface EventPublisher {

    void publish(AccountEvent event);
}
