package com.nextbank.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferApiIntegrationTest extends AbstractIntegrationTest {

    static final String PROBLEM = "application/problem+json";

    /** The customer on whose behalf the API tests act. */
    static final UUID ALICE = UUID.randomUUID();
    static final String ALICE_TOKEN = TestJwt.customer(ALICE);

    private RequestSpecification api() {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + ALICE_TOKEN);
    }

    private static Map<String, Object> body(String from, String to, String amount) {
        return Map.of("fromAccountId", from, "toAccountId", to, "amount", Map.of("amount", amount, "currency", "EUR"));
    }

    private ValidatableResponse create(String key, Map<String, Object> body) {
        return api().header("Idempotency-Key", key).body(body).post("/api/v1/transfers").then();
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    @Test
    void acceptsATransferAsynchronouslyThenReportsItsOutcome() {
        String from = id(), to = id();
        var created = create(id(), body(from, to, "40.00")).statusCode(202)
                .body("status", equalTo("PENDING"))
                .body("fromAccountId", equalTo(from))
                .body("toAccountId", equalTo(to))
                .body("amount.amount", equalTo("40.00"))
                .body("failureCode", nullValue())
                .body("ledgerTransactionId", nullValue())
                .extract();
        String transferId = created.path("id");
        assertThat(created.header("Location")).endsWith("/api/v1/transfers/" + transferId);

        api().get("/api/v1/transfers/{id}", transferId).then().statusCode(200).body("status", equalTo("PENDING"));

        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);
        processor.processDue();

        api().get("/api/v1/transfers/{id}", transferId).then().statusCode(200)
                .body("status", equalTo("COMPLETED"))
                .body("ledgerTransactionId", equalTo(ledgerTx.toString()));
    }

    @Test
    void aRefusedTransferShowsWhyItFailed() {
        String transferId = create(id(), body(id(), id(), "9999.00")).statusCode(202).extract().path("id");
        LedgerStub.refuses(422, "insufficient-funds");
        processor.processDue();

        api().get("/api/v1/transfers/{id}", transferId).then().statusCode(200)
                .body("status", equalTo("FAILED"))
                .body("failureCode", equalTo("INSUFFICIENT_FUNDS"))
                .body("ledgerTransactionId", nullValue());
    }

    @Test
    void anExactRetryReturnsTheSameTransferWith200AndCreatesNothingNew() {
        String key = id(), from = id(), to = id();
        String first = create(key, body(from, to, "10.00")).statusCode(202).extract().path("id");

        create(key, body(from, to, "10.00")).statusCode(200).body("id", equalTo(first)).body("status", equalTo("PENDING"));
        create(key, body(from, to, "10.0")).statusCode(200).body("id", equalTo(first)); // same amount, other scale

        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isEqualTo(1);
    }

    @Test
    void aRetryAfterCompletionReportsTheCurrentState() {
        String key = id(), from = id(), to = id();
        String transferId = create(key, body(from, to, "10.00")).statusCode(202).extract().path("id");
        LedgerStub.executes(UUID.randomUUID());
        processor.processDue();

        create(key, body(from, to, "10.00")).statusCode(200).body("id", equalTo(transferId))
                .body("status", equalTo("COMPLETED"));
    }

    @Test
    void reusingAKeyForADifferentRequestIs409() {
        String key = id(), from = id(), to = id();
        create(key, body(from, to, "10.00")).statusCode(202);

        create(key, body(from, to, "11.00")).statusCode(409).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:idempotency-conflict"));
        create(key, body(to, from, "10.00")).statusCode(409);
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isEqualTo(1);
    }

    @Test
    void validatesTheRequest() {
        String path = "/api/v1/transfers";
        api().body(body(id(), id(), "1.00")).post(path).then().statusCode(400); // no Idempotency-Key
        api().header("Idempotency-Key", "nope").body(body(id(), id(), "1.00")).post(path).then().statusCode(400);
        api().header("Idempotency-Key", id()).body(Map.of("toAccountId", id())).post(path).then().statusCode(400)
                .contentType(PROBLEM).body("errors.field", hasItem("fromAccountId"))
                .body("errors.field", hasItem("amount"));
        api().header("Idempotency-Key", id()).body(body(id(), id(), "abc")).post(path).then().statusCode(400);
        api().header("Idempotency-Key", id()).body("{broken").post(path).then().statusCode(400).contentType(PROBLEM);
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isZero();
    }

    @Test
    void businessRuleViolationsAre422AndNothingIsStored() {
        String a = id();
        for (String amount : new String[] {"0.00", "-5.00", "10.005"}) {
            create(id(), body(a, id(), amount)).statusCode(422).contentType(PROBLEM)
                    .body("type", equalTo("urn:nextbank:problem:business-rule-violation"));
        }
        create(id(), body(a, a, "1.00")).statusCode(422);
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isZero();
    }

    @Test
    void unknownAndMalformedIdsUseProblemDocuments() {
        String unknown = id();
        api().get("/api/v1/transfers/{id}", unknown).then().statusCode(404).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:transfer-not-found"))
                .body("detail", containsString(unknown)).body("correlationId", notNullValue());
        api().get("/api/v1/transfers/{id}", "not-a-uuid").then().statusCode(400).contentType(PROBLEM);
    }

    @Test
    void thePublicCorrelationIdFollowsTheTransferIntoTheAsynchronousLedgerCall() {
        api().header("X-Correlation-Id", "api-trace-9").header("Idempotency-Key", id())
                .body(body(id(), id(), "5.00")).post("/api/v1/transfers").then().statusCode(202)
                .header("X-Correlation-Id", equalTo("api-trace-9"));
        LedgerStub.executes(UUID.randomUUID());

        processor.processDue();

        LedgerStub.SERVER.verify(postRequestedFor(urlEqualTo(LedgerStub.PATH))
                .withHeader("X-Correlation-Id", WireMock.equalTo("api-trace-9")));
    }

    @Test
    void openApiDocumentDescribesTheApi() {
        api().get("/v3/api-docs").then().statusCode(200)
                .body("info.title", equalTo("nextBank Transfer Service"))
                .body("paths", hasKey("/api/v1/transfers"))
                .body("paths", hasKey("/api/v1/transfers/{transferId}"));
    }
}
