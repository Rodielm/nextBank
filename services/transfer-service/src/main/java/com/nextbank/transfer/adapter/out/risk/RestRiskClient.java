package com.nextbank.transfer.adapter.out.risk;

import com.nextbank.transfer.adapter.out.remote.InternalApi;
import com.nextbank.transfer.adapter.out.remote.InternalApi.Answer;
import com.nextbank.transfer.application.RiskOutcome;
import com.nextbank.transfer.application.RiskUnavailableException;
import com.nextbank.transfer.application.port.RiskClient;
import com.nextbank.transfer.domain.Transfer;
import java.util.Map;

/**
 * HTTP adapter to the risk service. Fails CLOSED: an answer that is a definitive refusal of our request (4xx) is
 * treated as "rejected", never as an approval. Only "no answer at all" is retried.
 */
public class RestRiskClient implements RiskClient {

    private final InternalApi api;

    public RestRiskClient(InternalApi api) {
        this.api = api;
    }

    @Override
    public RiskOutcome assess(Transfer t) {
        Map<String, Object> body = Map.of("transferId", t.id(), "initiatedBy", t.initiatedBy(),
                "fromAccountId", t.fromAccountId(), "toAccountId", t.toAccountId(),
                "amount", Map.of("amount", t.amount().amount().toPlainString(),
                        "currency", t.amount().currency().getCurrencyCode()));
        Answer a = api.post("/internal/v1/assessments", body);
        if (a.status() == 200 || a.status() == 201) {
            return switch (a.body().path("decision").asString("")) {
                case "APPROVED" -> new RiskOutcome.Approved();
                case "REJECTED" -> new RiskOutcome.Rejected(a.body().path("reasonCode").asString("UNSPECIFIED"));
                default -> throw new RiskUnavailableException("the risk service sent a decision we do not understand", null);
            };
        }
        return new RiskOutcome.Rejected("risk-service-refused-request:" + a.problemSlug());
    }
}
