package com.nextbank.account;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The internal hold API over HTTP: status codes, problem types and who may call it. */
class HoldApiIntegrationTest extends AbstractApiTest {

    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final String service = TestJwt.service();
    final String aliceToken = TestJwt.customer(alice);
    final String adminToken = TestJwt.admin();

    private RequestSpecification as(String token) {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + token);
    }

    private static Map<String, Object> money(String amount) {
        return Map.of("amount", amount, "currency", "EUR");
    }

    private String open(UUID customer) {
        return as(adminToken).body(Map.of("customerId", customer.toString(), "currency", "EUR"))
                .post("/api/v1/accounts").then().statusCode(201).extract().path("id");
    }

    private void fund(String account, String amount) {
        as(adminToken).header("Idempotency-Key", UUID.randomUUID().toString()).body(Map.of("amount", money(amount)))
                .post("/api/v1/accounts/{id}/fundings", account).then().statusCode(201);
    }

    private Map<String, Object> hold(UUID transfer, String from, String to, UUID by, String amount) {
        return Map.of("transferId", transfer.toString(), "initiatedBy", by.toString(), "fromAccountId", from,
                "toAccountId", to, "amount", money(amount));
    }

    @Test
    void reserveSettleAndReleaseSpeakHttpCorrectly() {
        String a = open(alice), b = open(bob);
        fund(a, "100.00");
        UUID t1 = UUID.randomUUID(), t2 = UUID.randomUUID();

        as(service).body(hold(t1, a, b, alice, "60.00")).post("/internal/v1/ledger/holds")
                .then().statusCode(201).body("status", equalTo("HELD"), "amount.amount", equalTo("60.00"));
        as(service).body(hold(t1, a, b, alice, "60.00")).post("/internal/v1/ledger/holds").then().statusCode(200);
        as(aliceToken).get("/api/v1/accounts/{id}", a).then().statusCode(200)
                .body("balance.amount", equalTo("100.00"), "reserved.amount", equalTo("60.00"),
                        "available.amount", equalTo("40.00"));

        as(service).body(hold(t2, a, b, alice, "40.01")).post("/internal/v1/ledger/holds")
                .then().statusCode(422).body("type", equalTo("urn:nextbank:problem:insufficient-funds"));
        as(service).body(hold(t1, a, b, alice, "61.00")).post("/internal/v1/ledger/holds")
                .then().statusCode(409).body("type", equalTo("urn:nextbank:problem:idempotency-conflict"));

        String journal = as(service).post("/internal/v1/ledger/holds/{id}/settle", t1).then().statusCode(200)
                .body("status", equalTo("SETTLED")).extract().path("ledgerTransactionId");
        as(service).post("/internal/v1/ledger/holds/{id}/settle", t1).then().statusCode(200)
                .body("ledgerTransactionId", equalTo(journal)); // a replay names the SAME journal transaction
        as(service).get("/internal/v1/ledger/holds/{id}", t1).then().body("ledgerTransactionId", equalTo(journal));
        as(service).post("/internal/v1/ledger/holds/{id}/release", t1).then().statusCode(409)
                .body("type", equalTo("urn:nextbank:problem:hold-not-active"));
        as(aliceToken).get("/api/v1/accounts/{id}", a).then().body("balance.amount", equalTo("40.00"), "reserved.amount", equalTo("0.00"));

        as(service).body(hold(t2, a, b, alice, "10.00")).post("/internal/v1/ledger/holds").then().statusCode(201);
        as(service).post("/internal/v1/ledger/holds/{id}/release", t2).then().statusCode(200).body("status", equalTo("RELEASED"));
        as(service).post("/internal/v1/ledger/holds/{id}/settle", t2).then().statusCode(409);
        as(service).get("/internal/v1/ledger/holds/{id}", t2).then().statusCode(200).body("status", equalTo("RELEASED"));
        as(service).get("/internal/v1/ledger/holds/{id}", UUID.randomUUID()).then().statusCode(404)
                .body("type", equalTo("urn:nextbank:problem:hold-not-found"));
    }

    @Test
    void reservingMoneyOfSomeoneElseIsRefusedLikeAMissingAccount() {
        String a = open(alice), b = open(bob);
        fund(a, "100.00");
        as(service).body(hold(UUID.randomUUID(), a, b, bob, "1.00")).post("/internal/v1/ledger/holds")
                .then().statusCode(403).body("type", equalTo("urn:nextbank:problem:not-account-owner"));
        as(service).body(hold(UUID.randomUUID(), UUID.randomUUID().toString(), b, bob, "1.00")).post("/internal/v1/ledger/holds")
                .then().statusCode(403).body("type", equalTo("urn:nextbank:problem:not-account-owner"));
    }

    @Test
    void onlyTheServiceIdentityReachesTheHoldEndpoints() {
        String a = open(alice), b = open(bob);
        UUID t = UUID.randomUUID();
        for (String token : new String[] {aliceToken, adminToken}) {
            as(token).body(hold(t, a, b, alice, "1.00")).post("/internal/v1/ledger/holds").then().statusCode(403);
            as(token).post("/internal/v1/ledger/holds/{id}/settle", t).then().statusCode(403);
            as(token).post("/internal/v1/ledger/holds/{id}/release", t).then().statusCode(403);
            as(token).get("/internal/v1/ledger/holds/{id}", t).then().statusCode(403);
        }
        given().port(port).contentType(ContentType.JSON).body(hold(t, a, b, alice, "1.00"))
                .post("/internal/v1/ledger/holds").then().statusCode(401);
    }

    @Test
    void malformedHoldRequestsAreRejected() {
        as(service).body(Map.of("transferId", "not-a-uuid")).post("/internal/v1/ledger/holds").then().statusCode(400);
        as(service).body(Map.of("amount", money("1.00"))).post("/internal/v1/ledger/holds").then().statusCode(400);
    }

    @Test
    void aBlockedSenderGets422CustomerBlockedOnEveryOutgoingEntryPoint() {
        String a = open(alice), b = open(bob);
        fund(a, "100.00");
        jdbc.update("insert into customer_block (customer_id, blocked, as_of, updated_at) values (?, true, now(), now())", alice);
        UUID t = UUID.randomUUID();

        as(service).body(hold(t, a, b, alice, "1.00")).post("/internal/v1/ledger/holds")
                .then().statusCode(422).body("type", equalTo("urn:nextbank:problem:customer-blocked"));
        as(service).body(Map.of("transferId", t.toString(), "initiatedBy", alice.toString(), "fromAccountId", a,
                "toAccountId", b, "amount", money("1.00"))).post("/internal/v1/ledger/transfers")
                .then().statusCode(422).body("type", equalTo("urn:nextbank:problem:customer-blocked"));
        as(aliceToken).body(Map.of("customerId", alice.toString(), "currency", "EUR")).post("/api/v1/accounts")
                .then().statusCode(422).body("type", equalTo("urn:nextbank:problem:customer-blocked"));
        // reading is unaffected
        as(aliceToken).get("/api/v1/accounts/{id}", a).then().statusCode(200);
    }
}
