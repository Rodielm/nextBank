package com.nextbank.transfer.adapter.out.messaging;

import com.nextbank.transfer.application.outbox.OutboxRelay;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "nextbank.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxRelay relay;

    OutboxRelayScheduler(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${nextbank.outbox.relay.poll-interval:200ms}")
    void poll() {
        try {
            relay.relayDue();
        } catch (RuntimeException e) {
            log.error("Outbox relay round failed", e);
        }
    }
}
