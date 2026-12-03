package com.nextbank.customer.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.customer.application.event.CustomerBlocked;
import com.nextbank.customer.application.event.CustomerEmailChanged;
import com.nextbank.customer.application.event.CustomerEvent;
import com.nextbank.customer.application.event.CustomerRegistered;
import com.nextbank.customer.application.event.CustomerUnblocked;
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
    final Instant at = Instant.parse("2026-12-01T09:00:00.123456Z");

    private JsonNode golden(String name) throws Exception {
        return json.readTree(Files.readString(CONTRACTS.resolve(name + ".example.json")));
    }

    private JsonNode emit(CustomerEvent e) {
        return json.readTree(serializer.serialize(e));
    }

    @Test
    void customerRegisteredHasExactlyTheDocumentedStructure() throws Exception {
        var e = new CustomerRegistered(UUID.randomUUID(), at, "trace-123", UUID.randomUUID(), "Alice Example", "a@x.test");
        assertThat(JsonShape.of(emit(e))).isEqualTo(JsonShape.of(golden("CustomerRegistered")));
    }

    @Test
    void customerEmailChangedHasExactlyTheDocumentedStructure() throws Exception {
        var e = new CustomerEmailChanged(UUID.randomUUID(), at, "trace-123", UUID.randomUUID(), "Alice Example", "a@x.test");
        assertThat(JsonShape.of(emit(e))).isEqualTo(JsonShape.of(golden("CustomerEmailChanged")));
    }

    @Test
    void blockAndUnblockHaveExactlyTheDocumentedStructure() throws Exception {
        UUID id = UUID.randomUUID();
        var blocked = emit(new CustomerBlocked(UUID.randomUUID(), at, "trace-123", id));
        var unblocked = emit(new CustomerUnblocked(UUID.randomUUID(), at, "trace-123", id));
        assertThat(JsonShape.of(blocked)).isEqualTo(JsonShape.of(golden("CustomerBlocked")));
        assertThat(JsonShape.of(unblocked)).isEqualTo(JsonShape.of(golden("CustomerUnblocked")));
        assertThat(blocked.path("eventType").asString()).isEqualTo("CustomerBlocked");
        assertThat(unblocked.path("eventType").asString()).isEqualTo("CustomerUnblocked");
        assertThat(blocked.path("data").path("customerId").asString()).isEqualTo(id.toString());
    }

    @Test
    void envelopeAndDataCarryTheRightValues() {
        UUID id = UUID.randomUUID();
        JsonNode actual = emit(new CustomerRegistered(UUID.randomUUID(), at, "trace-123", id, "Alice Example", "a@x.test"));
        assertThat(actual.path("eventType").asString()).isEqualTo("CustomerRegistered");
        assertThat(actual.path("eventVersion").asInt()).isEqualTo(1);
        assertThat(actual.path("source").asString()).isEqualTo("customer-service");
        assertThat(actual.path("occurredAt").asString()).isEqualTo("2026-12-01T09:00:00.123456Z");
        assertThat(actual.path("data").path("customerId").asString()).isEqualTo(id.toString());
        assertThat(actual.path("data").path("email").asString()).isEqualTo("a@x.test");
    }

    @Test
    void correlationIdIsOmittedWhenThereIsNone() {
        var e = new CustomerRegistered(UUID.randomUUID(), at, null, UUID.randomUUID(), "A", "a@x.test");
        assertThat(emit(e).has("correlationId")).isFalse();
    }
}
