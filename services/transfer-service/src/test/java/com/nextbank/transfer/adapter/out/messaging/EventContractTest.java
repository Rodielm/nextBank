package com.nextbank.transfer.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.transfer.application.event.TransferCompleted;
import com.nextbank.transfer.application.event.TransferFailed;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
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
    final Instant at = Instant.parse("2026-11-30T12:00:05.654321Z");

    private JsonNode golden(String name) throws Exception {
        return json.readTree(Files.readString(CONTRACTS.resolve(name + ".example.json")));
    }

    private final TransferCompleted completed = new TransferCompleted(UUID.randomUUID(), Instant.parse("2026-11-30T12:00:05.654321Z"),
            "trace-123", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Money.eur("30"), UUID.randomUUID());
    private final TransferFailed failed = new TransferFailed(UUID.randomUUID(), Instant.parse("2026-11-30T12:00:06Z"),
            "trace-123", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Money.eur("500"),
            FailureCode.INSUFFICIENT_FUNDS);

    @Test
    void transferCompletedHasExactlyTheDocumentedStructure() throws Exception {
        assertThat(JsonShape.of(json.readTree(serializer.serialize(completed))))
                .isEqualTo(JsonShape.of(golden("TransferCompleted")));
    }

    @Test
    void transferFailedHasExactlyTheDocumentedStructure() throws Exception {
        assertThat(JsonShape.of(json.readTree(serializer.serialize(failed))))
                .isEqualTo(JsonShape.of(golden("TransferFailed")));
    }

    @Test
    void completedCarriesTheRightValuesAndMoneyIsAString() {
        JsonNode n = json.readTree(serializer.serialize(completed));
        assertThat(n.path("eventType").asString()).isEqualTo("TransferCompleted");
        assertThat(n.path("source").asString()).isEqualTo("transfer-service");
        assertThat(n.path("eventVersion").asInt()).isEqualTo(1);
        assertThat(n.path("data").path("transferId").asString()).isEqualTo(completed.transferId().toString());
        assertThat(n.path("data").path("initiatedBy").asString()).isEqualTo(completed.initiatedBy().toString());
        assertThat(n.path("data").path("amount").path("amount").isString()).isTrue();
        assertThat(n.path("data").path("amount").path("amount").asString()).isEqualTo("30.00");
        assertThat(n.path("data").path("ledgerTransactionId").asString()).isEqualTo(completed.ledgerTransactionId().toString());
    }

    @Test
    void failedCarriesTheReasonCode() {
        JsonNode n = json.readTree(serializer.serialize(failed));
        assertThat(n.path("eventType").asString()).isEqualTo("TransferFailed");
        assertThat(n.path("data").path("failureCode").asString()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(n.path("data").has("ledgerTransactionId")).isFalse();
    }
}
