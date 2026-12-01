package com.nextbank.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.nextbank.transfer.application.TransferCommand;
import com.nextbank.transfer.application.TransferInitiationService;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.SagaStep;
import com.nextbank.transfer.domain.Transfer;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The saga end to end against a real PostgreSQL, with the ledger's holds and the risk service faked by WireMock:
 * the happy path, every compensation, and the "no answer" cases that must be retried rather than failed.
 */
class TransferSagaIntegrationTest extends AbstractIntegrationTest {

    static final String HOLDS = "/internal/v1/ledger/holds";
    static final String ASSESS = "/internal/v1/assessments";
    static final UUID LEDGER_TX = UUID.randomUUID();

    TransferInitiationService reviewing;

    @BeforeEach
    void reviewAbove1000() {
        reviewing = new TransferInitiationService(repository, Clock.systemUTC(), Money.eur("1000.00"));
    }

    private Transfer initiate(String amount) {
        return reviewing.initiate(Callers.anyCustomer(), UUID.randomUUID(),
                new TransferCommand(UUID.randomUUID(), UUID.randomUUID(), Money.eur(amount), "trace-saga")).transfer();
    }

    private Transfer reload(Transfer t) {
        return repository.findById(t.id()).orElseThrow();
    }

    private void ledgerReserves(String status) {
        LedgerStub.SERVER.stubFor(post(urlEqualTo(HOLDS)).willReturn(json(201, "{\"status\":\"" + status + "\"}")));
    }

    private void ledgerSettles() {
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/settle")).willReturn(
                json(200, "{\"status\":\"SETTLED\",\"ledgerTransactionId\":\"" + LEDGER_TX + "\"}")));
    }

    private void ledgerReleases() {
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/release")).willReturn(json(200, "{\"status\":\"RELEASED\"}")));
    }

    private void riskSays(String decision, String reason) {
        RiskStub.SERVER.stubFor(post(urlEqualTo(ASSESS)).willReturn(json(201, "{\"decision\":\"" + decision + "\""
                + (reason == null ? "" : ",\"reasonCode\":\"" + reason + "\"") + "}")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder problem(int status, String slug) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json")
                .withBody("{\"type\":\"urn:nextbank:problem:" + slug + "\"}");
    }

    private int calls(com.github.tomakehurst.wiremock.WireMockServer server, String urlRegex) {
        return server.countRequestsMatching(postRequestedFor(urlMatching(urlRegex)).build()).getCount();
    }

    private void drain() {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(30)).until(() -> {
            processor.processDue();
            return jdbc.queryForObject("select count(*) from transfer where status = 'PENDING'", Integer.class) == 0;
        });
    }

    private List<String> remoteCallOrder() {
        return java.util.stream.Stream.concat(LedgerStub.SERVER.getAllServeEvents().stream(), RiskStub.SERVER.getAllServeEvents().stream())
                .sorted(Comparator.comparing((ServeEvent e) -> e.getRequest().getLoggedDate()))
                .map(e -> e.getRequest().getUrl().replaceAll("/[0-9a-f-]{36}", "")).toList();
    }

    // ------------------------------------------------------------------ happy path and routing

    @Test
    void aLargeTransferIsReservedAssessedAndSettledInThatOrder() {
        ledgerReserves("HELD");
        riskSays("APPROVED", null);
        ledgerSettles();
        Transfer t = initiate("2500.00");
        assertThat(t.sagaStep()).isEqualTo(SagaStep.RESERVE);

        drain();

        Transfer done = reload(t);
        assertThat(done.status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(done.ledgerTransactionId()).isEqualTo(LEDGER_TX);
        assertThat(remoteCallOrder()).containsExactly(HOLDS, ASSESS, HOLDS + "/settle");
        assertThat(jdbc.queryForObject("select count(*) from outbox_event where event_type = 'TransferCompleted'", Integer.class)).isEqualTo(1);
    }

    @Test
    void aSmallTransferNeverTouchesTheHoldsOrTheRiskService() {
        LedgerStub.executes(LEDGER_TX);
        Transfer t = initiate("999.99");
        assertThat(t.sagaStep()).isNull();

        drain();

        assertThat(reload(t).status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(calls(LedgerStub.SERVER, HOLDS + ".*")).isZero();
        assertThat(RiskStub.SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void theThresholdIsInclusive() {
        assertThat(initiate("1000.00").sagaStep()).isEqualTo(SagaStep.RESERVE);
    }

    @Test
    void theRoutingIsDecidedOnceAndStoredSoAConfigChangeCannotReRouteInFlightWork() {
        Transfer t = initiate("5000.00");
        TransferInitiationService threshold10k = new TransferInitiationService(repository, Clock.systemUTC(), Money.eur("10000.00"));
        assertThat(threshold10k.initiate(Callers.anyCustomer(), UUID.randomUUID(),
                new TransferCommand(UUID.randomUUID(), UUID.randomUUID(), Money.eur("5000.00"), null)).transfer().sagaStep()).isNull();
        assertThat(reload(t).sagaStep()).isEqualTo(SagaStep.RESERVE);
    }

    // ------------------------------------------------------------------ compensation

    @Test
    void aRiskRejectionReleasesTheMoneyAndFailsTheTransferWithItsReason() {
        ledgerReserves("HELD");
        riskSays("REJECTED", "AMOUNT_LIMIT_EXCEEDED");
        ledgerReleases();
        Transfer t = initiate("2500.00");

        drain();

        Transfer failed = reload(t);
        assertThat(failed.status()).isEqualTo(TransferStatus.FAILED);
        assertThat(failed.failureCode()).isEqualTo(FailureCode.RISK_REJECTED);
        assertThat(remoteCallOrder()).containsExactly(HOLDS, ASSESS, HOLDS + "/release");
        assertThat(jdbc.queryForObject("select payload from outbox_event where event_type = 'TransferFailed'", String.class))
                .contains("\"failureCode\":\"RISK_REJECTED\"");
    }

    @Test
    void insufficientFundsAtReservationFailsAtOnceWithNothingToRelease() {
        LedgerStub.SERVER.stubFor(post(urlEqualTo(HOLDS)).willReturn(problem(422, "insufficient-funds")));
        Transfer t = initiate("2500.00");

        drain();

        assertThat(reload(t).failureCode()).isEqualTo(FailureCode.INSUFFICIENT_FUNDS);
        assertThat(remoteCallOrder()).containsExactly(HOLDS);
    }

    @Test
    void anExpiredHoldAtSettlementIsCompensatedAndFailsAsHoldExpired() {
        ledgerReserves("HELD");
        riskSays("APPROVED", null);
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/settle")).willReturn(problem(409, "hold-expired")));
        ledgerReleases();
        Transfer t = initiate("2500.00");

        drain();

        assertThat(reload(t).failureCode()).isEqualTo(FailureCode.HOLD_EXPIRED);
        assertThat(calls(LedgerStub.SERVER, HOLDS + "/[^/]+/release")).isEqualTo(1);
    }

    @Test
    void aDestinationThatCannotReceiveIsCompensatedWithTheLedgersReason() {
        ledgerReserves("HELD");
        riskSays("APPROVED", null);
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/settle")).willReturn(problem(409, "invalid-account-state")));
        ledgerReleases();
        Transfer t = initiate("2500.00");

        drain();

        assertThat(reload(t).failureCode()).isEqualTo(FailureCode.ACCOUNT_NOT_ACTIVE);
    }

    // ------------------------------------------------------------------ no answer: retry, never fail

    @Test
    void anUnavailableRiskServiceKeepsTheMoneyHeldAndTheStepIsNotRepeatedOnceRiskReturns() {
        ledgerReserves("HELD");
        ledgerSettles();
        RiskStub.SERVER.stubFor(post(urlEqualTo(ASSESS)).willReturn(aResponse().withStatus(503)));
        Transfer t = initiate("2500.00");

        await().atMost(Duration.ofSeconds(5)).until(() -> {
            processor.processDue();
            return RiskStub.SERVER.countRequestsMatching(postRequestedFor(urlEqualTo(ASSESS)).build()).getCount() >= 2;
        });
        Transfer waiting = reload(t);
        assertThat(waiting.status()).as("risk down delays the transfer, never fails it").isEqualTo(TransferStatus.PENDING);
        assertThat(waiting.sagaStep()).isEqualTo(SagaStep.ASSESS);
        assertThat(calls(LedgerStub.SERVER, HOLDS)).as("the reservation is not repeated while waiting").isEqualTo(1);

        riskSays("APPROVED", null);
        drain();

        assertThat(reload(t).status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(calls(LedgerStub.SERVER, HOLDS)).isEqualTo(1);
        assertThat(calls(LedgerStub.SERVER, HOLDS + "/[^/]+/settle")).isEqualTo(1);
    }

    @Test
    void aSettlementThatTimesOutIsRepeatedNotFailedAndNeverReleased() {
        ledgerReserves("HELD");
        riskSays("APPROVED", null);
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/settle")).inScenario("slow").whenScenarioStateIs("Started")
                .willSetStateTo("replayed").willReturn(json(200, "{}").withFixedDelay(1500)));
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/settle")).inScenario("slow").whenScenarioStateIs("replayed")
                .willReturn(json(200, "{\"status\":\"SETTLED\",\"ledgerTransactionId\":\"" + LEDGER_TX + "\"}")));
        Transfer t = initiate("2500.00");

        drain();

        assertThat(reload(t).status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(calls(LedgerStub.SERVER, HOLDS + "/[^/]+/settle")).isEqualTo(2);
        assertThat(calls(LedgerStub.SERVER, HOLDS + "/[^/]+/release")).isZero();
        assertThat(calls(LedgerStub.SERVER, HOLDS)).isEqualTo(1);
    }

    @Test
    void aWorkerThatDiesAfterAssessmentIsReplacedAndResumesAtSettlement() {
        ledgerSettles();
        Transfer t = initiate("2500.00");
        jdbc.update("update transfer set saga_step = 'SETTLE' where id = ?", t.id()); // what the dead worker had recorded

        drain();

        assertThat(reload(t).status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(remoteCallOrder()).containsExactly(HOLDS + "/settle");
    }

    @Test
    void aWorkerThatDiesWhileReleasingIsReplacedAndStillFailsWithTheDecidedReason() {
        ledgerReleases();
        Transfer t = initiate("2500.00");
        jdbc.update("update transfer set saga_step = 'RELEASE', pending_failure = 'RISK_REJECTED' where id = ?", t.id());

        drain();

        Transfer failed = reload(t);
        assertThat(failed.failureCode()).isEqualTo(FailureCode.RISK_REJECTED);
        assertThat(remoteCallOrder()).containsExactly(HOLDS + "/release");
    }

    @Test
    void aReleaseThatFindsTheMoneyAlreadySettledNeverFailsTheTransfer() {
        LedgerStub.SERVER.stubFor(post(urlMatching(HOLDS + "/[^/]+/release")).willReturn(problem(409, "hold-not-active")));
        Transfer t = initiate("2500.00");
        jdbc.update("update transfer set saga_step = 'RELEASE', pending_failure = 'RISK_REJECTED' where id = ?", t.id());

        await().atMost(Duration.ofSeconds(5)).until(() -> {
            processor.processDue();
            return calls(LedgerStub.SERVER, HOLDS + "/[^/]+/release") >= 2;
        });

        assertThat(reload(t).status()).as("money moved: someone must reconcile it by hand").isEqualTo(TransferStatus.PENDING);
    }

    // ------------------------------------------------------------------ plumbing

    @Test
    void everyRemoteCallCarriesTheServiceTokenAndTheOriginatingCorrelationId() {
        ledgerReserves("HELD");
        riskSays("APPROVED", null);
        ledgerSettles();
        Transfer t = initiate("2500.00");

        drain();

        for (var server : List.of(LedgerStub.SERVER, RiskStub.SERVER)) {
            assertThat(server.getAllServeEvents()).isNotEmpty().allSatisfy(e -> {
                assertThat(e.getRequest().header("Authorization").firstValue()).isEqualTo("Bearer " + TestSecurity.SERVICE_TOKEN);
                assertThat(e.getRequest().header("X-Correlation-Id").firstValue()).isEqualTo("trace-saga");
            });
        }
        assertThat(reload(t).status()).isEqualTo(TransferStatus.COMPLETED);
    }

    @Test
    void theDatabaseRefusesAHalfDescribedCompensation() {
        Transfer t = initiate("2500.00");
        assertThatThrownBy(() -> jdbc.update("update transfer set saga_step = 'RELEASE' where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update transfer set pending_failure = 'RISK_REJECTED' where id = ?", t.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aStaleWorkerCannotSkipOrRepeatAStep() {
        Transfer t = initiate("2500.00");
        var claim = repository.claimDue(10, java.time.Instant.now(), Duration.ofSeconds(30)).getFirst();
        UUID stale = UUID.randomUUID();
        assertThat(repository.advanceStep(t.id(), stale, SagaStep.RESERVE, SagaStep.ASSESS, null, java.time.Instant.now())).isFalse();
        assertThat(repository.advanceStep(t.id(), claim.token(), SagaStep.ASSESS, SagaStep.SETTLE, null, java.time.Instant.now()))
                .as("the transfer is at RESERVE, not ASSESS").isFalse();
        assertThat(repository.advanceStep(t.id(), claim.token(), SagaStep.RESERVE, SagaStep.ASSESS, null, java.time.Instant.now())).isTrue();
        assertThat(repository.advanceStep(t.id(), claim.token(), SagaStep.RESERVE, SagaStep.ASSESS, null, java.time.Instant.now()))
                .as("already advanced").isFalse();
        assertThat(reload(t).sagaStep()).isEqualTo(SagaStep.ASSESS);
    }
}
