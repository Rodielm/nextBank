package com.nextbank.notification.adapter.in.messaging;

import com.nextbank.notification.application.EventProcessor;
import io.awspring.cloud.sqs.annotation.SqsListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQS entry point. The message is deleted from the queue only if this method RETURNS: any exception leaves it
 * to be redelivered after a backoff, and after maxReceiveCount deliveries SQS moves it to the DLQ.
 */
@Component
@ConditionalOnProperty(name = "nextbank.notification.listener.enabled", havingValue = "true", matchIfMissing = true)
class NotificationEventListener {

    private final EventProcessor processor;
    private final EventParser parser;

    NotificationEventListener(EventProcessor processor, JsonMapper json) {
        this.processor = processor;
        this.parser = new EventParser(json);
    }

    @SqsListener("${nextbank.notification.queue-name}")
    void onMessage(@Payload String body) {
        processor.process(parser.parse(body));
    }
}
