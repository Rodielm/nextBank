package com.nextbank.notification.adapter.in.messaging;

import com.nextbank.notification.application.ReceivedEvent;
import com.nextbank.notification.domain.MalformedEventException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parses the wire envelope of contracts/events. STRICT about what it needs (a missing id is a poison message),
 * TOLERANT about what it does not (unknown fields and unknown event types are ignored, as the contract promises).
 */
class EventParser {

    private static final int SUPPORTED_VERSION = 1;

    private final JsonMapper json;

    EventParser(JsonMapper json) {
        this.json = json;
    }

    ReceivedEvent parse(String body) {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (JacksonException e) {
            throw new MalformedEventException("not valid JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw new MalformedEventException("event must be a JSON object");
        }
        UUID eventId = uuid(root, "eventId");
        String type = text(root, "eventType");
        return switch (type) {
            case "AccountOpened" -> {
                JsonNode data = known(root);
                yield new ReceivedEvent.AccountOpened(eventId, instant(root), uuid(data, "accountId"),
                        uuid(data, "customerId"));
            }
            case "TransferCompleted" -> {
                JsonNode data = known(root);
                JsonNode amount = object(data, "amount");
                yield new ReceivedEvent.TransferCompleted(eventId, instant(root), uuid(data, "transferId"),
                        optionalUuid(data, "initiatedBy"), uuid(data, "fromAccountId"), uuid(data, "toAccountId"), text(amount, "amount"),
                        text(amount, "currency"));
            }
            case "TransferFailed" -> {
                JsonNode data = known(root);
                JsonNode amount = object(data, "amount");
                yield new ReceivedEvent.TransferFailed(eventId, instant(root), uuid(data, "transferId"),
                        optionalUuid(data, "initiatedBy"), uuid(data, "fromAccountId"), uuid(data, "toAccountId"), text(amount, "amount"),
                        text(amount, "currency"), text(data, "failureCode"));
            }
            case "CustomerRegistered", "CustomerEmailChanged" -> {
                JsonNode data = known(root);
                yield new ReceivedEvent.CustomerContactLearned(eventId, instant(root), uuid(data, "customerId"),
                        text(data, "email"));
            }
            default -> new ReceivedEvent.Ignored(eventId, type);
        };
    }

    /** Checks the version of an event type we do handle, and returns its data object. */
    private JsonNode known(JsonNode root) {
        JsonNode version = root.path("eventVersion");
        if (!version.isInt() || version.asInt() != SUPPORTED_VERSION) {
            throw new MalformedEventException("unsupported eventVersion " + version + " for " + root.path("eventType").asString());
        }
        return object(root, "data");
    }

    private static JsonNode object(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (!node.isObject()) {
            throw new MalformedEventException("missing object field '" + field + "'");
        }
        return node;
    }

    private static String text(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (!node.isString() || node.asString().isBlank()) {
            throw new MalformedEventException("missing text field '" + field + "'");
        }
        return node.asString();
    }

    /** Absent means "an older event": allowed. Present but not a UUID is still a poison message. */
    private static UUID optionalUuid(JsonNode parent, String field) {
        return parent.path(field).isMissingNode() || parent.path(field).isNull() ? null : uuid(parent, field);
    }

    private static UUID uuid(JsonNode parent, String field) {
        try {
            return UUID.fromString(text(parent, field));
        } catch (IllegalArgumentException e) {
            throw new MalformedEventException("field '" + field + "' is not a UUID", e);
        }
    }

    private static Instant instant(JsonNode root) {
        try {
            return Instant.parse(text(root, "occurredAt"));
        } catch (DateTimeParseException e) {
            throw new MalformedEventException("occurredAt is not an ISO-8601 instant", e);
        }
    }
}
