package com.nextbank.account.adapter.in.scheduling;

import com.nextbank.account.application.HoldService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Releases holds whose orchestrator never came back (ADR-0013), so funds cannot stay locked forever. Each hold is
 * released in its own transaction, so one failure never blocks the others. Safe to run on several replicas: the
 * release locks the hold row and re-checks its state.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "nextbank.account.hold.janitor.enabled", havingValue = "true", matchIfMissing = true)
class HoldJanitorScheduler {

    private static final Logger log = LoggerFactory.getLogger(HoldJanitorScheduler.class);
    private static final int BATCH = 50;

    private final HoldService holds;

    HoldJanitorScheduler(HoldService holds) {
        this.holds = holds;
    }

    @Scheduled(fixedDelayString = "${nextbank.account.hold.janitor.interval:30s}")
    void releaseExpired() {
        try {
            for (UUID id : holds.findExpired(BATCH)) {
                try {
                    if (holds.releaseIfExpired(id)) {
                        log.warn("Released expired hold of transfer {}", id);
                    }
                } catch (RuntimeException e) {
                    log.error("Could not release expired hold of transfer {}", id, e);
                }
            }
        } catch (RuntimeException e) {
            log.error("Hold janitor round failed", e);
        }
    }
}
