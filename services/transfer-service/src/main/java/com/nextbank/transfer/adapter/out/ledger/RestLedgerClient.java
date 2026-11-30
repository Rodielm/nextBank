package com.nextbank.transfer.adapter.out.ledger;

import com.nextbank.transfer.application.LedgerOutcome;
import com.nextbank.transfer.application.LedgerUnavailableException;
import com.nextbank.transfer.application.port.LedgerClient;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Transfer;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP adapter to the Account context. Maps the ledger's answer to either a DEFINITIVE outcome or a
 * {@link LedgerUnavailableException}. The circuit breaker counts only the latter: a business refusal such as
 * "insufficient funds" is a healthy response and must never open the circuit.
 */
public class RestLedgerClient implements LedgerClient {

    private static final String PROBLEM_PREFIX = "urn:nextbank:problem:";

    private final RestClient http;
    private final CircuitBreaker breaker;
    private final JsonMapper json;

    public RestLedgerClient(RestClient http, CircuitBreaker breaker, JsonMapper json) {
        this.http = http;
        this.breaker = breaker;
        this.json = json;
    }

    @Override
    public LedgerOutcome execute(Transfer transfer) {
        try {
            return breaker.executeSupplier(() -> call(transfer));
        } catch (CallNotPermittedException e) {
            throw new LedgerUnavailableException("circuit breaker is open", e);
        }
    }

    private LedgerOutcome call(Transfer t) {
        Map<String, Object> body = Map.of("transferId", t.id(), "fromAccountId", t.fromAccountId(),
                "toAccountId", t.toAccountId(),
                "amount", Map.of("amount", t.amount().amount().toPlainString(),
                        "currency", t.amount().currency().getCurrencyCode()));
        String correlationId = MDC.get("correlationId");
        try {
            return http.post().uri("/internal/v1/ledger/transfers").contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> {
                        if (correlationId != null) {
                            h.set("X-Correlation-Id", correlationId);
                        }
                    })
                    .body(body)
                    .exchange((request, response) -> interpret(response.getStatusCode(),
                            response.getBody().readAllBytes()));
        } catch (RestClientException e) {
            throw new LedgerUnavailableException("ledger call failed: " + e.getMessage(), e);
        }
    }

    private LedgerOutcome interpret(HttpStatusCode status, byte[] payload) throws IOException {
        int code = status.value();
        if (status.is5xxServerError() || code == 429 || code == 408) {
            throw new LedgerUnavailableException("ledger answered HTTP " + code, null);
        }
        JsonNode body;
        try {
            body = json.readTree(payload);
        } catch (JacksonException e) {
            // e.g. an HTML error page from a proxy: not an answer from the ledger, so not a definitive one
            throw new LedgerUnavailableException("ledger answered HTTP " + code + " with an unreadable body", e);
        }
        if (code == 200 || code == 201) {
            JsonNode tx = body.path("transactionId");
            if (!tx.isString()) {
                throw new LedgerUnavailableException("ledger success response had no transactionId", null);
            }
            return new LedgerOutcome.Executed(UUID.fromString(tx.asString()));
        }
        // Remaining 4xx: a definitive refusal. Classify by the RFC 9457 problem type.
        return new LedgerOutcome.Rejected(classify(code, body.path("type").asString("")));
    }

    static FailureCode classify(int status, String problemType) {
        String slug = problemType.startsWith(PROBLEM_PREFIX) ? problemType.substring(PROBLEM_PREFIX.length()) : "";
        return switch (slug) {
            case "insufficient-funds" -> FailureCode.INSUFFICIENT_FUNDS;
            case "account-not-found" -> FailureCode.ACCOUNT_NOT_FOUND;
            case "invalid-account-state" -> FailureCode.ACCOUNT_NOT_ACTIVE;
            case "business-rule-violation" -> FailureCode.REJECTED_BY_LEDGER;
            default -> FailureCode.LEDGER_PROTOCOL_ERROR; // 400, idempotency-conflict, unknown: a bug on our side
        };
    }
}
