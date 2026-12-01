package com.nextbank.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.notification.application.ReceivedEvent;
import com.nextbank.notification.domain.MalformedEventException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** Consumer side of the contract: the parser must understand exactly the documents in contracts/events/v1. */
class EventParserTest {

    static final Path CONTRACTS = Path.of("../../contracts/events/v1");
    final JsonMapper json = JsonMapper.builder().build();
    final EventParser parser = new EventParser(json);

    private String golden(String name) throws Exception {
        return Files.readString(CONTRACTS.resolve(name + ".example.json"));
    }

    @Test
    void understandsTheAccountOpenedContract() throws Exception {
        var e = (ReceivedEvent.AccountOpened) parser.parse(golden("AccountOpened"));
        assertThat(e.eventId()).isEqualTo(UUID.fromString("3f0c9a52-6d1e-4b7e-9a3b-0c1d2e3f4a5b"));
        assertThat(e.accountId()).isEqualTo(UUID.fromString("4fc81056-2a43-4652-9593-b7f7354badc4"));
        assertThat(e.customerId()).isEqualTo(UUID.fromString("6f1c2f0e-0a56-4a1e-9d58-3b1a1a1a1a1a"));
    }

    @Test
    void understandsBothCustomerContracts() throws Exception {
        var registered = (ReceivedEvent.CustomerContactLearned) parser.parse(golden("CustomerRegistered"));
        assertThat(registered.customerId()).isEqualTo(UUID.fromString("6f1c2f0e-0a56-4a1e-9d58-3b1a1a1a1a1a"));
        assertThat(registered.email()).isEqualTo("alice@example.test");
        var changed = (ReceivedEvent.CustomerContactLearned) parser.parse(golden("CustomerEmailChanged"));
        assertThat(changed.email()).isEqualTo("alice@new-domain.test");
        assertThat(changed.occurredAt()).isAfterOrEqualTo(registered.occurredAt());
    }

    @Test
    void aCustomerEventWithoutAnEmailIsPoison() throws Exception {
        String broken = golden("CustomerRegistered").replaceAll("\"email\": \"[^\"]*\"", "\"email\": \"\"");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> parser.parse(broken))
                .isInstanceOf(com.nextbank.notification.domain.MalformedEventException.class);
    }

    @Test
    void understandsTheTransferCompletedContract() throws Exception {
        var e = (ReceivedEvent.TransferCompleted) parser.parse(golden("TransferCompleted"));
        assertThat(e.transferId()).isEqualTo(UUID.fromString("a526dcc4-c4ab-4447-9b6c-8c70357095aa"));
        assertThat(e.initiatedBy()).isEqualTo(UUID.fromString("d1aed223-a1e2-4b59-960d-283dd7072df6"));
        assertThat(e.fromAccountId()).isEqualTo(UUID.fromString("10e86129-1731-42ed-8438-a4370a3553b0"));
        assertThat(e.toAccountId()).isEqualTo(UUID.fromString("068bfef4-c2fa-4b5f-bab6-ca75a6cae3b9"));
        assertThat(e.amount()).isEqualTo("30.00");
        assertThat(e.currency()).isEqualTo("EUR");
    }

    @Test
    void understandsTheTransferFailedContract() throws Exception {
        var e = (ReceivedEvent.TransferFailed) parser.parse(golden("TransferFailed"));
        assertThat(e.failureCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(e.amount()).isEqualTo("500.00");
    }

    @Test
    void eventsPublishedBeforeInitiatedByExistedStillParse() throws Exception {
        String legacy = golden("TransferFailed").replaceAll("\"initiatedBy\": \"[^\"]*\",\\s*", "");
        assertThat(legacy).doesNotContain("initiatedBy");
        var e = (ReceivedEvent.TransferFailed) parser.parse(legacy);
        assertThat(e.initiatedBy()).isNull();
    }

    @Test
    void anInitiatedByThatIsPresentButNotAUuidIsAPoisonMessage() throws Exception {
        String broken = golden("TransferFailed").replace("d1aed223-a1e2-4b59-960d-283dd7072df6", "not-a-uuid");
        assertThatThrownBy(() -> parser.parse(broken)).isInstanceOf(MalformedEventException.class);
    }

    @Test
    void ignoresUnknownFieldsBecauseTheContractAllowsAdditiveChanges() throws Exception {
        String withExtras = golden("TransferCompleted").replace("\"data\": {",
                "\"somethingNew\": {\"x\": 1}, \"data\": {\"newOptionalField\": \"hi\",");
        assertThat(parser.parse(withExtras)).isInstanceOf(ReceivedEvent.TransferCompleted.class);
    }

    @Test
    void anUnknownEventTypeIsIgnoredNotRejected() {
        var e = parser.parse("{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"LoyaltyPointsAwarded\",\"eventVersion\":1}");
        assertThat(e).isInstanceOfSatisfying(ReceivedEvent.Ignored.class,
                i -> assertThat(i.eventType()).isEqualTo("LoyaltyPointsAwarded"));
    }

    @Test
    void aKnownTypeInAnUnsupportedVersionIsAPoisonMessageNotSilentlyMisread() throws Exception {
        String v2 = golden("TransferCompleted").replace("\"eventVersion\": 1", "\"eventVersion\": 2");
        assertThatThrownBy(() -> parser.parse(v2)).isInstanceOf(MalformedEventException.class)
                .hasMessageContaining("unsupported eventVersion");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json", "[]", "\"text\"", "null", "{}", "{\"eventType\":\"AccountOpened\"}",
            "{\"eventId\":\"not-a-uuid\",\"eventType\":\"AccountOpened\"}"})
    void garbageIsRejectedAsMalformed(String body) {
        assertThatThrownBy(() -> parser.parse(body)).isInstanceOf(MalformedEventException.class);
    }

    @Test
    void missingRequiredFieldsAreRejected() throws Exception {
        for (String field : new String[] {"transferId", "fromAccountId", "toAccountId", "amount"}) {
            String broken = golden("TransferCompleted").replace("\"" + field + "\"", "\"renamed_" + field + "\"");
            assertThatThrownBy(() -> parser.parse(broken)).as("without " + field).isInstanceOf(MalformedEventException.class);
        }
        String noOccurredAt = golden("AccountOpened").replace("\"occurredAt\"", "\"x\"");
        assertThatThrownBy(() -> parser.parse(noOccurredAt)).isInstanceOf(MalformedEventException.class);
    }
}
