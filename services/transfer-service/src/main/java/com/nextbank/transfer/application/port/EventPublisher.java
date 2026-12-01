package com.nextbank.transfer.application.port;

import com.nextbank.transfer.application.event.TransferEvent;

/** Stores the event in the outbox. The implementation MUST join the caller's transaction. */
public interface EventPublisher {

    void publish(TransferEvent event);
}
