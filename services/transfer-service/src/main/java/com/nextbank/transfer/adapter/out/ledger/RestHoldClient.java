package com.nextbank.transfer.adapter.out.ledger;

import com.nextbank.transfer.adapter.out.remote.InternalApi;
import com.nextbank.transfer.adapter.out.remote.InternalApi.Answer;
import com.nextbank.transfer.application.HoldOutcome;
import com.nextbank.transfer.application.LedgerUnavailableException;
import com.nextbank.transfer.application.port.HoldClient;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Transfer;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** HTTP adapter to the ledger's fund-hold API. See {@link InternalApi} for what counts as a definitive answer. */
public class RestHoldClient implements HoldClient {

    private static final String BASE = "/internal/v1/ledger/holds";

    private final InternalApi api;

    public RestHoldClient(InternalApi api) {
        this.api = api;
    }

    @Override
    public HoldOutcome reserve(Transfer t) {
        Map<String, Object> body = Map.of("transferId", t.id(), "initiatedBy", t.initiatedBy(),
                "fromAccountId", t.fromAccountId(), "toAccountId", t.toAccountId(),
                "amount", Map.of("amount", t.amount().amount().toPlainString(),
                        "currency", t.amount().currency().getCurrencyCode()));
        Answer a = api.post(BASE, body);
        if (a.status() == 200 || a.status() == 201) {
            return byStatus(a); // a replay may find the hold already resolved
        }
        return new HoldOutcome.Rejected(RestLedgerClient.classify(a.status(), "urn:nextbank:problem:" + a.problemSlug()));
    }

    @Override
    public HoldOutcome settle(UUID transferId) {
        Answer a = api.post(BASE + "/" + transferId + "/settle", null);
        if (a.status() == 200) {
            HoldOutcome o = byStatus(a);
            if (o instanceof HoldOutcome.Held) {
                throw new LedgerUnavailableException("settle answered with a hold that is still HELD", null);
            }
            return o;
        }
        return switch (a.problemSlug()) {
            case "hold-expired" -> new HoldOutcome.Expired();
            case "hold-not-active" -> new HoldOutcome.Released(); // resolved the other way: nothing to settle
            case "hold-not-found" -> new HoldOutcome.Absent();
            default -> new HoldOutcome.Rejected(RestLedgerClient.classify(a.status(), "urn:nextbank:problem:" + a.problemSlug()));
        };
    }

    @Override
    public HoldOutcome release(UUID transferId) {
        Answer a = api.post(BASE + "/" + transferId + "/release", null);
        if (a.status() == 200) {
            HoldOutcome o = byStatus(a);
            // a hold we are releasing must come back RELEASED; anything else is surfaced to the orchestrator
            return o instanceof HoldOutcome.Released ? o : new HoldOutcome.Rejected(FailureCode.LEDGER_PROTOCOL_ERROR);
        }
        return switch (a.problemSlug()) {
            case "hold-not-found" -> new HoldOutcome.Absent();
            // 409 hold-not-active: it was SETTLED, so money moved. Never report it as released.
            default -> new HoldOutcome.Rejected(FailureCode.LEDGER_PROTOCOL_ERROR);
        };
    }

    private static HoldOutcome byStatus(Answer a) {
        JsonNode body = a.body();
        String status = body.path("status").asString("");
        return switch (status) {
            case "HELD" -> new HoldOutcome.Held();
            case "RELEASED" -> new HoldOutcome.Released();
            case "SETTLED" -> {
                JsonNode tx = body.path("ledgerTransactionId");
                if (!tx.isString()) {
                    throw new LedgerUnavailableException("a settled hold came without its ledger transaction id", null);
                }
                yield new HoldOutcome.Settled(UUID.fromString(tx.asString()));
            }
            default -> throw new LedgerUnavailableException("unknown hold status '" + status + "'", null);
        };
    }
}
