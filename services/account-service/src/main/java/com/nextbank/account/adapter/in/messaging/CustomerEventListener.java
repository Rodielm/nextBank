package com.nextbank.account.adapter.in.messaging;

import com.nextbank.account.application.CustomerBlockService;
import io.awspring.cloud.sqs.annotation.SqsListener;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQS entry point for the customer events this context cares about. The message is deleted only if this method
 * RETURNS; a malformed message throws, is redelivered, and ends in the DLQ after maxReceiveCount deliveries.
 * Event types this context does not use are acknowledged and ignored (the contract allows new types at any time).
 */
@Component
@ConditionalOnProperty(name = "nextbank.customer-events.listener.enabled", havingValue = "true", matchIfMissing = true)
class CustomerEventListener {

    private final CustomerBlockService blocks;
    private final JsonMapper json;

    CustomerEventListener(CustomerBlockService blocks, JsonMapper json) {
        this.blocks = blocks;
        this.json = json;
    }

    @SqsListener("${nextbank.customer-events.queue-name}")
    void onMessage(@Payload String body) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("customer event is not valid JSON", e);
        }
        String type = root.path("eventType").asString("");
        if (!type.equals("CustomerBlocked") && !type.equals("CustomerUnblocked")) {
            return;
        }
        UUID customerId = uuid(root.path("data").path("customerId").asString(""));
        Instant occurredAt = instant(root.path("occurredAt").asString(""));
        blocks.apply(customerId, type.equals("CustomerBlocked"), occurredAt);
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("customer event has no valid data.customerId", e);
        }
    }

    private static Instant instant(String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("customer event has no valid occurredAt", e);
        }
    }
}
