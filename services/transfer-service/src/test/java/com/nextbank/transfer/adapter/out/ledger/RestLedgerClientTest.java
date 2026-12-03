package com.nextbank.transfer.adapter.out.ledger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.nextbank.transfer.application.LedgerOutcome;
import com.nextbank.transfer.application.LedgerUnavailableException;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class RestLedgerClientTest {

    static final String PATH = "/internal/v1/ledger/transfers";
    static WireMockServer ledger;

    final Transfer transfer = Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), Money.eur("10.00"), Instant.parse("2026-01-01T00:00:00Z"));

    @BeforeAll
    static void start() {
        ledger = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        ledger.start();
    }

    @AfterAll
    static void stop() {
        ledger.stop();
    }

    @BeforeEach
    void reset() {
        ledger.resetAll();
    }

    private static CircuitBreaker neverOpens() {
        return CircuitBreaker.of("t", CircuitBreakerConfig.custom().slidingWindowSize(1000).minimumNumberOfCalls(1000)
                .recordExceptions(LedgerUnavailableException.class).build());
    }

    private static CircuitBreaker breaker(int window, Duration open) {
        return CircuitBreaker.of("t", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED).slidingWindowSize(window)
                .minimumNumberOfCalls(window).failureRateThreshold(50).waitDurationInOpenState(open)
                .permittedNumberOfCallsInHalfOpenState(1)
                .recordExceptions(LedgerUnavailableException.class).build());
    }

    /** A token source we can observe and break. */
    static final class FakeTokens implements ServiceTokenProvider {
        int invalidations;
        RuntimeException failure;

        @Override
        public String token() {
            if (failure != null) {
                throw failure;
            }
            return "svc-token-" + invalidations;
        }

        @Override
        public void invalidate() {
            invalidations++;
        }
    }

    FakeTokens tokens = new FakeTokens();

    private RestLedgerClient client(String baseUrl, CircuitBreaker breaker, Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(500)).build());
        factory.setReadTimeout(readTimeout);
        return new RestLedgerClient(RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build(), breaker,
                JsonMapper.builder().build(), tokens);
    }

    private RestLedgerClient client(CircuitBreaker breaker) {
        return client(ledger.baseUrl(), breaker, Duration.ofSeconds(2));
    }

    private void stub(int status, String body) {
        ledger.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", status >= 400 ? "application/problem+json" : "application/json").withBody(body)));
    }

    @Test
    void sendsTheTransferAsAnIdempotentLedgerCommand() {
        UUID tx = UUID.randomUUID();
        stub(201, "{\"transactionId\":\"" + tx + "\"}");

        LedgerOutcome outcome = client(neverOpens()).execute(transfer);

        assertThat(outcome).isEqualTo(new LedgerOutcome.Executed(tx));
        ledger.verify(postRequestedFor(urlEqualTo(PATH)).withRequestBody(equalToJson("""
                {"transferId":"%s","initiatedBy":"%s","fromAccountId":"%s","toAccountId":"%s",
                 "amount":{"amount":"10.00","currency":"EUR"}}
                """.formatted(transfer.id(), transfer.initiatedBy(), transfer.fromAccountId(), transfer.toAccountId()))));
    }

    @Test
    void aReplayIsReportedExactlyLikeTheFirstExecution() {
        UUID tx = UUID.randomUUID();
        stub(200, "{\"transactionId\":\"" + tx + "\"}");
        assertThat(client(neverOpens()).execute(transfer)).isEqualTo(new LedgerOutcome.Executed(tx));
    }

    @ParameterizedTest
    @CsvSource({
            "422, insufficient-funds, INSUFFICIENT_FUNDS",
            "404, account-not-found, ACCOUNT_NOT_FOUND",
            "409, invalid-account-state, ACCOUNT_NOT_ACTIVE",
            "403, not-account-owner, NOT_AUTHORIZED",
            "422, business-rule-violation, REJECTED_BY_LEDGER",
            "422, customer-blocked, CUSTOMER_BLOCKED",
            "409, idempotency-conflict, LEDGER_PROTOCOL_ERROR",
            "400, invalid-request, LEDGER_PROTOCOL_ERROR",
            "422, something-new, LEDGER_PROTOCOL_ERROR"})
    void definitiveRefusalsAreClassifiedByProblemType(int status, String slug, FailureCode expected) {
        stub(status, "{\"type\":\"urn:nextbank:problem:" + slug + "\",\"status\":" + status + "}");
        assertThat(client(neverOpens()).execute(transfer)).isEqualTo(new LedgerOutcome.Rejected(expected));
    }

    @ParameterizedTest
    @CsvSource({"500", "502", "503", "504", "429", "408"})
    void serverTroubleMeansNoDefinitiveAnswer(int status) {
        stub(status, "{}");
        assertThatThrownBy(() -> client(neverOpens()).execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
    }

    @Test
    void aNonJsonErrorPageIsNotMistakenForARefusal() {
        ledger.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(404)
                .withHeader("Content-Type", "text/html").withBody("<html>nginx 404</html>")));
        assertThatThrownBy(() -> client(neverOpens()).execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
    }

    @Test
    void aSuccessWithoutATransactionIdIsNotTrusted() {
        stub(201, "{}");
        assertThatThrownBy(() -> client(neverOpens()).execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
    }

    @Test
    void aSlowLedgerTimesOutInsteadOfHoldingTheWorkerForever() {
        ledger.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(201).withFixedDelay(2_000)
                .withHeader("Content-Type", "application/json").withBody("{\"transactionId\":\"" + UUID.randomUUID() + "\"}")));
        RestLedgerClient slow = client(ledger.baseUrl(), neverOpens(), Duration.ofMillis(300));

        long start = System.nanoTime();
        assertThatThrownBy(() -> slow.execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    }

    @Test
    void aDownLedgerIsUnavailableNotAnUnhandledException() {
        RestLedgerClient nobody = client("http://127.0.0.1:1", neverOpens(), Duration.ofSeconds(1));
        assertThatThrownBy(() -> nobody.execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
    }

    @Test
    void authenticatesAsTheServiceAndNamesTheUserItActsFor() {
        stub(201, "{\"transactionId\":\"" + UUID.randomUUID() + "\"}");

        client(neverOpens()).execute(transfer);

        ledger.verify(postRequestedFor(urlEqualTo(PATH))
                .withHeader("Authorization", equalTo("Bearer svc-token-0"))
                .withRequestBody(equalToJson("{\"initiatedBy\":\"" + transfer.initiatedBy() + "\"}", true, true)));
    }

    @Test
    void aRejectedServiceTokenIsDroppedAndTheTransferIsRetriedNotFailed() {
        stub(401, "{}");

        assertThatThrownBy(() -> client(neverOpens()).execute(transfer)).isInstanceOf(LedgerUnavailableException.class)
                .hasMessageContaining("401");

        assertThat(tokens.invalidations).as("the cached token must be forgotten so the retry fetches a new one").isEqualTo(1);
    }

    @Test
    void aMissingServiceRoleIsOurMisconfigurationAndNeverFailsTheCustomersTransfer() {
        stub(403, "{\"type\":\"urn:nextbank:problem:forbidden\"}");
        assertThatThrownBy(() -> client(neverOpens()).execute(transfer)).isInstanceOf(LedgerUnavailableException.class)
                .hasMessageContaining("service role");
    }

    @Test
    void anIdentityProviderOutageDelaysTheTransferInsteadOfFailingIt() {
        tokens.failure = new IllegalStateException("connection refused");

        assertThatThrownBy(() -> client(neverOpens()).execute(transfer)).isInstanceOf(LedgerUnavailableException.class)
                .hasMessageContaining("service token");
        ledger.verify(0, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void forwardsTheCorrelationId() {
        stub(201, "{\"transactionId\":\"" + UUID.randomUUID() + "\"}");
        MDC.put("correlationId", "trace-42");
        try {
            client(neverOpens()).execute(transfer);
        } finally {
            MDC.remove("correlationId");
        }
        ledger.verify(postRequestedFor(urlEqualTo(PATH)).withHeader("X-Correlation-Id", equalTo("trace-42")));
    }

    @Test
    void theCircuitOpensAfterRepeatedFailuresAndThenStopsCallingTheLedger() {
        stub(503, "{}");
        CircuitBreaker breaker = breaker(4, Duration.ofSeconds(30));
        RestLedgerClient client = client(breaker);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(() -> client.execute(transfer)).isInstanceOf(LedgerUnavailableException.class)
                .hasMessageContaining("circuit breaker is open");
        ledger.verify(4, postRequestedFor(urlEqualTo(PATH))); // the 5th call never reached the network
    }

    @Test
    void businessRefusalsAreHealthyAnswersAndNeverOpenTheCircuit() {
        stub(422, "{\"type\":\"urn:nextbank:problem:insufficient-funds\"}");
        CircuitBreaker breaker = breaker(4, Duration.ofSeconds(30));
        RestLedgerClient client = client(breaker);

        for (int i = 0; i < 20; i++) {
            assertThat(client.execute(transfer)).isEqualTo(new LedgerOutcome.Rejected(FailureCode.INSUFFICIENT_FUNDS));
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void theCircuitRecoversThroughHalfOpenOnceTheLedgerIsBack() throws Exception {
        stub(503, "{}");
        CircuitBreaker breaker = breaker(2, Duration.ofMillis(200));
        RestLedgerClient client = client(breaker);
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> client.execute(transfer)).isInstanceOf(LedgerUnavailableException.class);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        UUID tx = UUID.randomUUID();
        stub(201, "{\"transactionId\":\"" + tx + "\"}");
        Thread.sleep(300); // wait out the open duration
        assertThat(client.execute(transfer)).isEqualTo(new LedgerOutcome.Executed(tx));
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
