package com.nextbank.account;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountApiIntegrationTest extends AbstractApiTest {

    static final String PROBLEM = "application/problem+json";

    static final String ADMIN_TOKEN = TestJwt.admin();
    static final String SERVICE_TOKEN = TestJwt.service();
    /** Which customer owns each account opened by these tests (the ledger needs it as `initiatedBy`). */
    static final Map<String, String> OWNERS = new java.util.concurrent.ConcurrentHashMap<>();

    /** The public API as an administrator, so these tests focus on API behaviour; security has its own suite. */
    private RequestSpecification api() {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + ADMIN_TOKEN);
    }

    /** The internal ledger API, as the Transfer Service calls it. */
    private RequestSpecification internal() {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + SERVICE_TOKEN);
    }

    private String openAccount() {
        String customer = UUID.randomUUID().toString();
        String id = api().body(Map.of("customerId", customer, "currency", "EUR"))
                .post("/api/v1/accounts").then().statusCode(201).extract().path("id");
        OWNERS.put(id, customer);
        return id;
    }

    private void fund(String accountId, String amount) {
        api().header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("amount", Map.of("amount", amount, "currency", "EUR")))
                .post("/api/v1/accounts/{id}/fundings", accountId).then().statusCode(201);
    }

    private static Map<String, Object> money(String amount) {
        return Map.of("amount", amount, "currency", "EUR");
    }

    // ---- accounts -------------------------------------------------------------------------------

    @Test
    void opensAnAccountAndReadsItBack() {
        String customer = UUID.randomUUID().toString();
        var created = api().body(Map.of("customerId", customer, "currency", "EUR"))
                .post("/api/v1/accounts")
                .then().statusCode(201)
                .body("customerId", equalTo(customer))
                .body("status", equalTo("OPEN"))
                .body("currency", equalTo("EUR"))
                .body("balance.amount", equalTo("0.00"))
                .body("openedAt", notNullValue())
                .extract();
        String id = created.path("id");
        OWNERS.put(id, customer);
        org.assertj.core.api.Assertions.assertThat(created.header("Location")).endsWith("/api/v1/accounts/" + id);

        api().get("/api/v1/accounts/{id}", id).then().statusCode(200)
                .body("id", equalTo(id)).body("balance.currency", equalTo("EUR"));
    }

    @Test
    void moneyAmountsTravelAsStringsNeverAsNumbers() {
        String id = openAccount();
        fund(id, "10.10");
        api().get("/api/v1/accounts/{id}", id).then().body("balance.amount", instanceOf(String.class))
                .body("balance.amount", equalTo("10.10"));
    }

    @Test
    void unknownAccountIsAProblemDocument() {
        String unknown = UUID.randomUUID().toString();
        api().get("/api/v1/accounts/{id}", unknown).then().statusCode(404)
                .contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:account-not-found"))
                .body("title", equalTo("Account not found"))
                .body("status", equalTo(404))
                .body("detail", containsString(unknown))
                .body("correlationId", notNullValue());
    }

    @Test
    void correlationIdIsEchoedWhenSafeAndReplacedWhenNot() {
        api().header("X-Correlation-Id", "trace-123.abc").get("/api/v1/accounts/{id}", UUID.randomUUID())
                .then().statusCode(404).header("X-Correlation-Id", equalTo("trace-123.abc"))
                .body("correlationId", equalTo("trace-123.abc"));

        String replaced = api().header("X-Correlation-Id", "bad value\twith spaces").get("/api/v1/accounts/{id}", UUID.randomUUID())
                .then().statusCode(404).header("X-Correlation-Id", not(containsString(" ")))
                .extract().header("X-Correlation-Id");
        UUID.fromString(replaced); // a fresh UUID was generated
    }

    @Test
    void invalidBodiesAreRejectedWith400AndFieldErrors() {
        api().body(Map.of("currency", "EUR")).post("/api/v1/accounts").then().statusCode(400).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:invalid-request"))
                .body("errors.field", org.hamcrest.Matchers.hasItem("customerId"));
        api().body(Map.of("customerId", UUID.randomUUID().toString(), "currency", "euro")).post("/api/v1/accounts")
                .then().statusCode(400).body("errors.field", org.hamcrest.Matchers.hasItem("currency"));
    }

    @Test
    void malformedJsonAndMalformedIdsAre400() {
        api().body("{not json").post("/api/v1/accounts").then().statusCode(400).contentType(PROBLEM)
                .body("correlationId", notNullValue());
        api().get("/api/v1/accounts/{id}", "not-a-uuid").then().statusCode(400).contentType(PROBLEM);
    }

    @Test
    void unsupportedCurrencyIsABusinessRuleViolation() {
        api().body(Map.of("customerId", UUID.randomUUID().toString(), "currency", "USD")).post("/api/v1/accounts")
                .then().statusCode(422).body("type", equalTo("urn:nextbank:problem:business-rule-violation"));
    }

    @Test
    void unknownRoutesUseTheSameEnvelope() {
        api().get("/api/v1/nothing-here").then().statusCode(404).contentType(PROBLEM)
                .body("correlationId", notNullValue());
    }

    // ---- funding --------------------------------------------------------------------------------

    @Test
    void fundingIsCreatedOnceAndReplayedAfterwards() {
        String id = openAccount();
        String key = UUID.randomUUID().toString();
        var body = Map.of("amount", money("100.00"));

        String tx = api().header("Idempotency-Key", key).body(body).post("/api/v1/accounts/{id}/fundings", id)
                .then().statusCode(201)
                .body("type", equalTo("FUNDING"))
                .body("reference", equalTo(key))
                .body("entries", hasSize(2))
                .extract().path("transactionId");

        api().header("Idempotency-Key", key).body(body).post("/api/v1/accounts/{id}/fundings", id)
                .then().statusCode(200).body("transactionId", equalTo(tx));

        api().get("/api/v1/accounts/{id}", id).then().body("balance.amount", equalTo("100.00"));
    }

    @Test
    void reusingAnIdempotencyKeyWithDifferentContentIs409() {
        String id = openAccount();
        String key = UUID.randomUUID().toString();
        api().header("Idempotency-Key", key).body(Map.of("amount", money("10.00")))
                .post("/api/v1/accounts/{id}/fundings", id).then().statusCode(201);
        api().header("Idempotency-Key", key).body(Map.of("amount", money("11.00")))
                .post("/api/v1/accounts/{id}/fundings", id).then().statusCode(409).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:idempotency-conflict"));
    }

    @Test
    void fundingValidatesHeaderAndAmount() {
        String id = openAccount();
        String path = "/api/v1/accounts/{id}/fundings";
        api().body(Map.of("amount", money("1.00"))).post(path, id).then().statusCode(400); // header missing
        api().header("Idempotency-Key", "not-a-uuid").body(Map.of("amount", money("1.00"))).post(path, id)
                .then().statusCode(400);
        for (String bad : new String[] {"abc", "1,5", "", "1e3"}) {
            api().header("Idempotency-Key", UUID.randomUUID().toString()).body(Map.of("amount", money(bad)))
                    .post(path, id).then().statusCode(400);
        }
        for (String rule : new String[] {"0.00", "-5.00", "10.005"}) {
            api().header("Idempotency-Key", UUID.randomUUID().toString()).body(Map.of("amount", money(rule)))
                    .post(path, id).then().statusCode(422)
                    .body("type", equalTo("urn:nextbank:problem:business-rule-violation"));
        }
        api().get("/api/v1/accounts/{id}", id).then().body("balance.amount", equalTo("0.00"));
    }

    @Test
    void fundingAnUnknownAccountIs404() {
        api().header("Idempotency-Key", UUID.randomUUID().toString()).body(Map.of("amount", money("1.00")))
                .post("/api/v1/accounts/{id}/fundings", UUID.randomUUID()).then().statusCode(404);
    }

    // ---- transactions ---------------------------------------------------------------------------

    @Test
    void transactionsArePagedNewestFirstWithAnOpaqueCursor() {
        String id = openAccount();
        fund(id, "10.00");
        fund(id, "20.00");
        fund(id, "30.00");

        String cursor = api().queryParam("limit", 2).get("/api/v1/accounts/{id}/transactions", id)
                .then().statusCode(200)
                .body("items", hasSize(2))
                .body("items[0].amount.amount", equalTo("30.00"))
                .body("items[1].amount.amount", equalTo("20.00"))
                .body("items[0].direction", equalTo("CREDIT"))
                .body("items[0].type", equalTo("FUNDING"))
                .body("nextCursor", notNullValue())
                .extract().path("nextCursor");

        api().queryParam("limit", 2).queryParam("cursor", cursor).get("/api/v1/accounts/{id}/transactions", id)
                .then().statusCode(200)
                .body("items", hasSize(1))
                .body("items[0].amount.amount", equalTo("10.00"))
                .body("nextCursor", nullValue());
    }

    @Test
    void invalidPagingParametersAre400() {
        String id = openAccount();
        String path = "/api/v1/accounts/{id}/transactions";
        api().queryParam("limit", 0).get(path, id).then().statusCode(400).contentType(PROBLEM);
        api().queryParam("limit", 101).get(path, id).then().statusCode(400);
        api().queryParam("limit", "x").get(path, id).then().statusCode(400);
        api().queryParam("cursor", "garbage!!").get(path, id).then().statusCode(400);
        api().get(path, UUID.randomUUID()).then().statusCode(404);
    }

    @Test
    void anEmptyAccountHasAnEmptyFirstPage() {
        api().get("/api/v1/accounts/{id}/transactions", openAccount()).then().statusCode(200)
                .body("items", hasSize(0)).body("nextCursor", nullValue());
    }

    // ---- internal transfers ---------------------------------------------------------------------

    private Map<String, Object> transfer(String transferId, String from, String to, String amount) {
        return Map.of("transferId", transferId, "initiatedBy", OWNERS.getOrDefault(from, UUID.randomUUID().toString()),
                "fromAccountId", from, "toAccountId", to, "amount", money(amount));
    }

    @Test
    void internalTransferMovesMoneyAndIsIdempotent() {
        String from = openAccount();
        String to = openAccount();
        fund(from, "100.00");
        String transferId = UUID.randomUUID().toString();
        var body = transfer(transferId, from, to, "40.00");

        String tx = internal().body(body).post("/internal/v1/ledger/transfers").then().statusCode(201)
                .body("type", equalTo("TRANSFER")).body("reference", equalTo(transferId)).body("entries", hasSize(2))
                .extract().path("transactionId");
        internal().body(body).post("/internal/v1/ledger/transfers").then().statusCode(200).body("transactionId", equalTo(tx));

        api().get("/api/v1/accounts/{id}", from).then().body("balance.amount", equalTo("60.00"));
        api().get("/api/v1/accounts/{id}", to).then().body("balance.amount", equalTo("40.00"));
    }

    @Test
    void insufficientFundsIs422WithoutLeakingBalances() {
        String from = openAccount();
        String to = openAccount();
        fund(from, "10.00");
        internal().body(transfer(UUID.randomUUID().toString(), from, to, "10.01")).post("/internal/v1/ledger/transfers")
                .then().statusCode(422).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:insufficient-funds"))
                .body("detail", not(containsString("10.00")));
        api().get("/api/v1/accounts/{id}", from).then().body("balance.amount", equalTo("10.00"));
    }

    @Test
    void internalTransferRuleViolationsUseTheRightStatus() {
        String a = openAccount();
        String b = openAccount();
        fund(a, "50.00");
        String path = "/internal/v1/ledger/transfers";
        internal().body(transfer(UUID.randomUUID().toString(), a, a, "1.00")).post(path).then().statusCode(422);
        internal().body(transfer(UUID.randomUUID().toString(), a, b, "0.00")).post(path).then().statusCode(422);
        internal().body(transfer(UUID.randomUUID().toString(), a, UUID.randomUUID().toString(), "1.00")).post(path)
                .then().statusCode(404);

        String id = UUID.randomUUID().toString();
        internal().body(transfer(id, a, b, "5.00")).post(path).then().statusCode(201);
        internal().body(transfer(id, a, b, "6.00")).post(path).then().statusCode(409)
                .body("type", equalTo("urn:nextbank:problem:idempotency-conflict"));
        internal().body(Map.of("fromAccountId", a)).post(path).then().statusCode(400);
    }

    // ---- OpenAPI --------------------------------------------------------------------------------

    @Test
    void openApiDocumentDescribesTheApi() {
        api().get("/v3/api-docs").then().statusCode(200)
                .body("info.title", equalTo("nextBank Account Service"))
                .body("paths", hasKey("/api/v1/accounts"))
                .body("paths", hasKey("/api/v1/accounts/{accountId}"))
                .body("paths", hasKey("/api/v1/accounts/{accountId}/transactions"))
                .body("paths", hasKey("/api/v1/accounts/{accountId}/fundings"))
                .body("paths", hasKey("/internal/v1/ledger/transfers"))
                .body("components.schemas", hasKey("MoneyDto"));
    }
}
