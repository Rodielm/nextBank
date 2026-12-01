package com.nextbank.account.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.account.application.event.AccountOpened;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Producer side of the contract: what we emit must have exactly the structure of contracts/events/v1. */
class EventContractTest {

    static final Path CONTRACTS = Path.of("../../contracts/events/v1");
    final JsonMapper json = JsonMapper.builder().build();
    final EventSerializer serializer = new EventSerializer(json);

    private JsonNode golden(String name) throws Exception {
        return json.readTree(Files.readString(CONTRACTS.resolve(name + ".example.json")));
    }

    private final AccountOpened event = new AccountOpened(UUID.randomUUID(), Instant.parse("2026-11-30T12:00:00.123456Z"),
            "trace-123", UUID.randomUUID(), UUID.randomUUID(), "EUR");

    @Test
    void accountOpenedHasExactlyTheDocumentedStructure() throws Exception {
        JsonNode actual = json.readTree(serializer.serialize(event));
        assertThat(JsonShape.of(actual)).isEqualTo(JsonShape.of(golden("AccountOpened")));
    }

    @Test
    void envelopeFieldsCarryTheRightValues() {
        JsonNode actual = json.readTree(serializer.serialize(event));
        assertThat(actual.path("eventId").asString()).isEqualTo(event.eventId().toString());
        assertThat(actual.path("eventType").asString()).isEqualTo("AccountOpened");
        assertThat(actual.path("eventVersion").asInt()).isEqualTo(1);
        assertThat(actual.path("source").asString()).isEqualTo("account-service");
        assertThat(actual.path("occurredAt").asString()).isEqualTo("2026-11-30T12:00:00.123456Z");
        assertThat(actual.path("correlationId").asString()).isEqualTo("trace-123");
        assertThat(actual.path("data").path("accountId").asString()).isEqualTo(event.accountId().toString());
        assertThat(actual.path("data").path("customerId").asString()).isEqualTo(event.customerId().toString());
        assertThat(actual.path("data").path("currency").asString()).isEqualTo("EUR");
    }

    @Test
    void correlationIdIsOmittedWhenThereIsNone() {
        AccountOpened noTrace = new AccountOpened(UUID.randomUUID(), Instant.now(), null, UUID.randomUUID(),
                UUID.randomUUID(), "EUR");
        assertThat(json.readTree(serializer.serialize(noTrace)).has("correlationId")).isFalse();
    }
}
