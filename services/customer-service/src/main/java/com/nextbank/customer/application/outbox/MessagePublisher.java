package com.nextbank.customer.application.outbox;

/** Outbound port to the broker. */
public interface MessagePublisher {

    /** @throws PublishFailedException when the broker did not confirm the message */
    void publish(OutboxMessage message);
}
