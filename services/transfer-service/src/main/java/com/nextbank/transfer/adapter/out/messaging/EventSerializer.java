package com.nextbank.transfer.adapter.out.messaging;

import com.nextbank.transfer.application.event.TransferCompleted;
import com.nextbank.transfer.application.event.TransferEvent;
import com.nextbank.transfer.application.event.TransferFailed;
import com.nextbank.transfer.domain.Money;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** The only place that knows the wire shape of transfer events (contracts/events/README.md). */
class EventSerializer {

    static final String SOURCE = "transfer-service";
    static final int VERSION = 1;

    private final JsonMapper json;

    EventSerializer(JsonMapper json) {
        this.json = json;
    }

    String eventType(TransferEvent event) {
        return switch (event) {
            case TransferCompleted e -> "TransferCompleted";
            case TransferFailed e -> "TransferFailed";
        };
    }

    String serialize(TransferEvent event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", event.eventId());
        envelope.put("eventType", eventType(event));
        envelope.put("eventVersion", VERSION);
        envelope.put("source", SOURCE);
        envelope.put("occurredAt", event.occurredAt());
        if (event.correlationId() != null) {
            envelope.put("correlationId", event.correlationId());
        }
        envelope.put("data", data(event));
        return json.writeValueAsString(envelope);
    }

    private static Map<String, Object> money(Money m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("amount", m.amount().toPlainString());
        out.put("currency", m.currency().getCurrencyCode());
        return out;
    }

    private Map<String, Object> data(TransferEvent event) {
        Map<String, Object> data = new LinkedHashMap<>();
        switch (event) {
            case TransferCompleted e -> {
                data.put("transferId", e.transferId());
                data.put("initiatedBy", e.initiatedBy());
                data.put("fromAccountId", e.fromAccountId());
                data.put("toAccountId", e.toAccountId());
                data.put("amount", money(e.amount()));
                data.put("ledgerTransactionId", e.ledgerTransactionId());
            }
            case TransferFailed e -> {
                data.put("transferId", e.transferId());
                data.put("initiatedBy", e.initiatedBy());
                data.put("fromAccountId", e.fromAccountId());
                data.put("toAccountId", e.toAccountId());
                data.put("amount", money(e.amount()));
                data.put("failureCode", e.failureCode().name());
            }
        }
        return data;
    }
}
