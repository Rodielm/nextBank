package com.nextbank.transfer.adapter.in.scheduling;

import com.nextbank.transfer.application.TransferProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the durable work queue. fixedDelay (not fixedRate) so rounds never overlap within one instance. */
@Component
@ConditionalOnProperty(name = "nextbank.transfer.processor.enabled", havingValue = "true", matchIfMissing = true)
class TransferProcessorScheduler {

    private static final Logger log = LoggerFactory.getLogger(TransferProcessorScheduler.class);

    private final TransferProcessor processor;

    TransferProcessorScheduler(TransferProcessor processor) {
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${nextbank.transfer.processor.poll-interval:250ms}")
    void poll() {
        try {
            processor.processDue();
        } catch (RuntimeException e) {
            // the scheduler must survive a database blip; the next round simply tries again
            log.error("Transfer processing round failed", e);
        }
    }
}
