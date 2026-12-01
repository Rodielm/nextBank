package com.nextbank.risk;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** The risk API against a real PostgreSQL. Default limits: 10000.00 per transfer, 5 per 10 min, 20000.00 per day. */
class RiskApiIntegrationTest extends AbstractApiTest {

    final String service = TestJwt.service();
    UUID user;

    @BeforeEach
    void freshUser() {
        user = UUID.randomUUID();
    }

    private RequestSpecification as(String token) {
        RequestSpecification spec = given().port(port).contentType(ContentType.JSON);
        return token == null ? spec : spec.header("Authorization", "Bearer " + token);
    }

    private Map<String, Object> request(UUID transfer, UUID by, String amount) {
        return Map.of("transferId", transfer.toString(), "initiatedBy", by.toString(),
                "fromAccountId", account(transfer, "from"), "toAccountId", account(transfer, "to"),
                "amount", Map.of("amount", amount, "currency", "EUR"));
    }

    /** Deterministic per transfer, so a retry of the same transfer is byte-for-byte the same request. */
    private static String account(UUID transfer, String side) {
        return UUID.nameUUIDFromBytes((transfer + side).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private int assess(UUID by, String amount) {
        return as(service).body(request(UUID.randomUUID(), by, amount)).post("/internal/v1/assessments").statusCode();
    }

    private String decision(UUID by, String amount) {
        return as(service).body(request(UUID.randomUUID(), by, amount)).post("/internal/v1/assessments")
                .then().extract().path("decision");
    }

    @Test
    void anOrdinaryTransferIsApprovedAndTheDecisionCanBeReadBack() {
        UUID t = UUID.randomUUID();
        as(service).body(request(t, user, "250.00")).post("/internal/v1/assessments")
                .then().statusCode(201).body("decision", equalTo("APPROVED"), "reasonCode", nullValue(),
                        "transferId", equalTo(t.toString()));
        as(service).get("/internal/v1/assessments/{id}", t).then().statusCode(200).body("decision", equalTo("APPROVED"));
        as(service).get("/internal/v1/assessments/{id}", UUID.randomUUID()).then().statusCode(404)
                .body("type", equalTo("urn:nextbank:problem:assessment-not-found"));
    }

    @Test
    void aTooLargeTransferIsRejectedWithItsReason() {
        as(service).body(request(UUID.randomUUID(), user, "10000.01")).post("/internal/v1/assessments")
                .then().statusCode(201).body("decision", equalTo("REJECTED"), "reasonCode", equalTo("AMOUNT_LIMIT_EXCEEDED"));
    }

    @Test
    void theSameTransferIsNeverReassessedEvenWhenTheHistoryChanged() {
        UUID t = UUID.randomUUID();
        as(service).body(request(t, user, "100.00")).post("/internal/v1/assessments").then().statusCode(201);
        for (int i = 0; i < 5; i++) {
            assertThat(assess(user, "1.00")).isEqualTo(201); // now the velocity budget is used up
        }
        as(service).body(request(t, user, "100.00")).post("/internal/v1/assessments")
                .then().statusCode(200).body("decision", equalTo("APPROVED")); // the original answer, not a new one
    }

    @Test
    void reusingATransferIdWithDifferentDetailsIsAConflict() {
        UUID t = UUID.randomUUID();
        as(service).body(request(t, user, "100.00")).post("/internal/v1/assessments").then().statusCode(201);
        as(service).body(request(t, user, "100.01")).post("/internal/v1/assessments").then().statusCode(409)
                .body("type", equalTo("urn:nextbank:problem:idempotency-conflict"));
        as(service).body(request(t, UUID.randomUUID(), "100.00")).post("/internal/v1/assessments").then().statusCode(409);
    }

    @Test
    void velocityRejectsTheSixthApprovedTransferInTheWindowButNotOtherUsers() {
        for (int i = 0; i < 5; i++) {
            assertThat(decision(user, "10.00")).isEqualTo("APPROVED");
        }
        as(service).body(request(UUID.randomUUID(), user, "10.00")).post("/internal/v1/assessments")
                .then().body("decision", equalTo("REJECTED"), "reasonCode", equalTo("VELOCITY_LIMIT_EXCEEDED"));
        assertThat(decision(UUID.randomUUID(), "10.00")).as("another user is unaffected").isEqualTo("APPROVED");
    }

    @Test
    void rejectedAttemptsDoNotCountTowardsTheLimits() {
        for (int i = 0; i < 8; i++) {
            assertThat(decision(user, "10000.01")).isEqualTo("REJECTED");
        }
        assertThat(decision(user, "10.00")).as("rejections moved no money, so they lock nobody out").isEqualTo("APPROVED");
    }

    @Test
    void theDailyLimitAppliesToTheRollingSum() {
        assertThat(decision(user, "9000.00")).isEqualTo("APPROVED");
        assertThat(decision(user, "9000.00")).isEqualTo("APPROVED");
        as(service).body(request(UUID.randomUUID(), user, "2000.01")).post("/internal/v1/assessments")
                .then().body("decision", equalTo("REJECTED"), "reasonCode", equalTo("DAILY_LIMIT_EXCEEDED"));
        assertThat(decision(user, "2000.00")).isEqualTo("APPROVED");
    }

    @Test
    void historyOlderThanTheWindowStopsCounting() {
        for (int i = 0; i < 5; i++) {
            decision(user, "10.00");
        }
        jdbc.execute("alter table risk_assessment disable trigger risk_assessment_immutable");
        try {
            jdbc.update("update risk_assessment set assessed_at = now() - interval '11 minutes' where initiated_by = ?", user);
        } finally {
            jdbc.execute("alter table risk_assessment enable trigger risk_assessment_immutable");
        }
        assertThat(decision(user, "10.00")).isEqualTo("APPROVED");
    }

    @Test
    void concurrentAssessmentsOfOneUserCountExactly() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID u = UUID.randomUUID();
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                tasks.add(() -> decision(u, "10.00"));
            }
            var results = ConcurrentRunner.runAll(12, tasks);
            assertThat(results).allMatch(ConcurrentRunner.Outcome::ok);
            assertThat(results.stream().filter(r -> "APPROVED".equals(r.value())).count())
                    .as("exactly the velocity budget, however the requests interleave (round %d)", round).isEqualTo(5);
        }
    }

    @Test
    void concurrentDuplicatesOfOneTransferProduceOneDecision() throws Exception {
        UUID t = UUID.randomUUID();
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            tasks.add(() -> as(service).body(request(t, user, "75.00")).post("/internal/v1/assessments").statusCode());
        }
        var results = ConcurrentRunner.runAll(12, tasks);
        assertThat(results).allMatch(ConcurrentRunner.Outcome::ok);
        assertThat(results.stream().filter(r -> r.value() == 201).count()).isEqualTo(1);
        assertThat(results.stream().filter(r -> r.value() == 200).count()).isEqualTo(11);
        assertThat(jdbc.queryForObject("select count(*) from risk_assessment where transfer_id = ?", Integer.class, t)).isEqualTo(1);
    }

    @Test
    void decisionsAreImmutableInTheDatabase() {
        UUID t = UUID.randomUUID();
        as(service).body(request(t, user, "10.00")).post("/internal/v1/assessments").then().statusCode(201);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> jdbc.update("update risk_assessment set decision = 'REJECTED', reason_code = 'AMOUNT_LIMIT_EXCEEDED' where transfer_id = ?", t))
                .isInstanceOf(DataAccessException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("delete from risk_assessment where transfer_id = ?", t))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void onlyTheRiskClientIdentityMayCall() {
        UUID t = UUID.randomUUID();
        for (String token : new String[] {TestJwt.customer(user), TestJwt.admin(), TestJwt.ledgerService()}) {
            as(token).body(request(t, user, "10.00")).post("/internal/v1/assessments").then().statusCode(403);
            as(token).get("/internal/v1/assessments/{id}", t).then().statusCode(403);
        }
        as(null).body(request(t, user, "10.00")).post("/internal/v1/assessments").then().statusCode(401);
        as(TestJwt.token().roles("risk-client").audience("account-service").sign()).body(request(t, user, "10.00"))
                .post("/internal/v1/assessments").then().statusCode(401);
        as(TestJwt.token().roles("risk-client").signedWithWrongKey().sign()).body(request(t, user, "10.00"))
                .post("/internal/v1/assessments").then().statusCode(401);
        as(TestJwt.token().roles("risk-client").lifetime(Duration.ofMinutes(-1)).sign()).body(request(t, user, "10.00"))
                .post("/internal/v1/assessments").then().statusCode(401);
        assertThat(jdbc.queryForObject("select count(*) from risk_assessment where transfer_id = ?", Integer.class, t)).isZero();
    }

    @Test
    void invalidInputsAreRefused() {
        as(service).body(Map.of("transferId", "x")).post("/internal/v1/assessments").then().statusCode(400);
        as(service).body(request(UUID.randomUUID(), user, "0.00")).post("/internal/v1/assessments").then().statusCode(422);
        as(service).body(request(UUID.randomUUID(), user, "-5.00")).post("/internal/v1/assessments").then().statusCode(422);
        var usd = Map.of("transferId", UUID.randomUUID().toString(), "initiatedBy", user.toString(),
                "fromAccountId", UUID.randomUUID().toString(), "toAccountId", UUID.randomUUID().toString(),
                "amount", Map.of("amount", "5.00", "currency", "USD"));
        as(service).body(usd).post("/internal/v1/assessments").then().statusCode(422);
        as(service).body(request(UUID.randomUUID(), user, "1.001")).post("/internal/v1/assessments").then().statusCode(422);
    }

    @Test
    void unknownEndpointsAreDeniedByDefault() {
        as(service).get("/api/v1/anything").then().statusCode(403);
    }
}
