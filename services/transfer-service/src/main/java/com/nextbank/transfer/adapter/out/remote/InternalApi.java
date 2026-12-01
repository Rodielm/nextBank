package com.nextbank.transfer.adapter.out.remote;

import com.nextbank.transfer.adapter.out.ledger.ServiceTokenProvider;
import com.nextbank.transfer.application.DependencyUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.util.function.BiFunction;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One authenticated call to an internal service, reduced to either a DEFINITIVE answer (an HTTP status and its JSON
 * body, success or business refusal) or a "no definitive answer" exception. The circuit breaker counts only the
 * latter: a refusal such as "insufficient funds" is a healthy response and must never open the circuit.
 *
 * <p>Not definitive: timeouts and connection errors, 5xx/429/408, a body that is not JSON (a proxy's error page), no
 * service token (identity provider down: it delays work, never fails it), 401 (our token was refused: dropped, the
 * retry fetches a new one) and a 403 that is not an ownership refusal (OUR role is missing: our misconfiguration).
 */
public final class InternalApi {

    public record Answer(int status, JsonNode body) {
        public String problemSlug() {
            String type = body.path("type").asString("");
            return type.startsWith("urn:nextbank:problem:") ? type.substring("urn:nextbank:problem:".length()) : "";
        }
    }

    private final RestClient http;
    private final CircuitBreaker breaker;
    private final JsonMapper json;
    private final ServiceTokenProvider tokens;
    private final String registration;
    private final BiFunction<String, Throwable, DependencyUnavailableException> unavailable;

    public InternalApi(RestClient http, CircuitBreaker breaker, JsonMapper json, ServiceTokenProvider tokens,
            String registration, BiFunction<String, Throwable, DependencyUnavailableException> unavailable) {
        this.http = http;
        this.breaker = breaker;
        this.json = json;
        this.tokens = tokens;
        this.registration = registration;
        this.unavailable = unavailable;
    }

    public Answer post(String uri, Object body) {
        try {
            return breaker.executeSupplier(() -> send(uri, body));
        } catch (CallNotPermittedException e) {
            throw unavailable.apply("circuit breaker is open", e);
        }
    }

    private Answer send(String uri, Object body) {
        String correlationId = MDC.get("correlationId");
        String token;
        try {
            token = tokens.token(registration);
        } catch (RuntimeException e) {
            throw unavailable.apply("could not obtain a service token: " + e.getMessage(), e);
        }
        try {
            var request = http.method(HttpMethod.POST).uri(uri).contentType(MediaType.APPLICATION_JSON).headers(h -> {
                h.setBearerAuth(token);
                if (correlationId != null) {
                    h.set("X-Correlation-Id", correlationId);
                }
            });
            if (body != null) {
                request.body(body);
            }
            return request.exchange((req, response) -> interpret(response.getStatusCode(), response.getBody().readAllBytes()));
        } catch (RestClientException e) {
            throw unavailable.apply("call to " + uri + " failed: " + e.getMessage(), e);
        }
    }

    private Answer interpret(HttpStatusCode status, byte[] payload) throws IOException {
        int code = status.value();
        if (status.is5xxServerError() || code == 429 || code == 408) {
            throw unavailable.apply("answered HTTP " + code, null);
        }
        if (code == 401) {
            tokens.invalidate(registration);
            throw unavailable.apply("rejected our service token (401)", null);
        }
        JsonNode body;
        try {
            body = json.readTree(payload);
        } catch (JacksonException e) {
            throw unavailable.apply("answered HTTP " + code + " with an unreadable body", e);
        }
        Answer answer = new Answer(code, body);
        if (code == 403 && !answer.problemSlug().equals("not-account-owner")) {
            throw unavailable.apply("forbade the call itself (403): check the service role", null);
        }
        return answer;
    }
}
