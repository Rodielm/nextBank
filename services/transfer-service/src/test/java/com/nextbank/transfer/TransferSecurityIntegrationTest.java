package com.nextbank.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

/** Authentication, roles, ownership of transfers, per-user idempotency, and how the ledger is called. */
class TransferSecurityIntegrationTest extends AbstractIntegrationTest {

    static final String PROBLEM = "application/problem+json";
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final String aliceToken = TestJwt.customer(alice);
    final String bobToken = TestJwt.customer(bob);
    final String adminToken = TestJwt.admin();

    private RequestSpecification as(String token) {
        RequestSpecification spec = given().port(port).contentType(ContentType.JSON);
        return token == null ? spec : spec.header("Authorization", "Bearer " + token);
    }

    private static Map<String, Object> body(String from, String to, String amount) {
        return Map.of("fromAccountId", from, "toAccountId", to, "amount", Map.of("amount", amount, "currency", "EUR"));
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private String createAs(String token, String key, Map<String, Object> body) {
        return as(token).header("Idempotency-Key", key).body(body).post("/api/v1/transfers").then()
                .statusCode(202).extract().path("id");
    }

    // ================================================================= authentication

    static List<String> rejectedTokens() {
        return List.of("no token", "garbage", "expired", "not yet valid", "wrong audience",
                "service token (audience account-service)", "wrong issuer", "signed with another key", "unsigned (alg none)");
    }

    private static String tokenFor(String kind) {
        var t = TestJwt.token().subject(UUID.randomUUID()).roles("customer");
        return switch (kind) {
            case "no token" -> null;
            case "garbage" -> "not.a.jwt";
            case "expired" -> t.lifetime(Duration.ofSeconds(-120)).sign();
            case "not yet valid" -> t.notBefore(Instant.now().plus(Duration.ofHours(1))).sign();
            case "wrong audience" -> t.audience("somebody-else").sign();
            case "service token (audience account-service)" -> TestJwt.service();
            case "wrong issuer" -> t.issuer("http://evil.example/realms/nextbank").sign();
            case "signed with another key" -> t.signedWithWrongKey().sign();
            case "unsigned (alg none)" -> t.unsigned();
            default -> throw new IllegalArgumentException(kind);
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedTokens")
    void everyInvalidTokenIsRejectedWith401AndNeverReasonsAboutWhy(String kind) {
        as(tokenFor(kind)).header("Idempotency-Key", id()).body(body(id(), id(), "1.00")).post("/api/v1/transfers").then()
                .statusCode(401).contentType(PROBLEM)
                .header("WWW-Authenticate", containsString("Bearer"))
                .body("type", equalTo("urn:nextbank:problem:unauthenticated"))
                .body("detail", equalTo("A valid bearer access token is required."))
                .body("correlationId", notNullValue());
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).as("nothing was created").isZero();
    }

    @Test
    void onlyHealthAndApiDocsArePublicAndUnknownPathsDenyByDefault() {
        as(null).get("/actuator/health").then().statusCode(200);
        as(null).get("/v3/api-docs").then().statusCode(200);
        as(null).get("/api/v1/anything").then().statusCode(401);
        as(aliceToken).get("/api/v1/anything").then().statusCode(403); // fail closed: not a listed route
        as(aliceToken).get("/actuator/env").then().statusCode(403);
    }

    // ================================================================= roles

    @Test
    void anAdminCannotInitiateATransferNobodyMovesMoneyTheyDoNotOwn() {
        as(adminToken).header("Idempotency-Key", id()).body(body(id(), id(), "1.00")).post("/api/v1/transfers").then()
                .statusCode(403).contentType(PROBLEM).body("type", equalTo("urn:nextbank:problem:forbidden"));
        assertThat(jdbc.queryForObject("select count(*) from transfer", Integer.class)).isZero();
    }

    @Test
    void aServiceRoleTokenWithTheRightAudienceStillGetsNothingFromThisApi() {
        String ledgerClient = TestJwt.token().subject(UUID.randomUUID()).roles("ledger-client").sign(); // aud = transfer-service
        as(ledgerClient).header("Idempotency-Key", id()).body(body(id(), id(), "1.00")).post("/api/v1/transfers").then().statusCode(403);
        as(ledgerClient).get("/api/v1/transfers/{id}", UUID.randomUUID()).then().statusCode(403);
    }

    @Test
    void tokensWithNoOrUnknownRolesGrantNothing() {
        for (String token : new String[] {TestJwt.token().subject(alice).sign(),
                TestJwt.token().subject(alice).roles("superuser", "root").sign()}) {
            as(token).header("Idempotency-Key", id()).body(body(id(), id(), "1.00")).post("/api/v1/transfers").then().statusCode(403);
            as(token).get("/api/v1/transfers/{id}", UUID.randomUUID()).then().statusCode(403);
        }
    }

    // ================================================================= identity comes from the token

    @Test
    void theInitiatorIsTheTokenSubjectAndNeverSomethingTheClientSays() {
        Map<String, Object> forged = new java.util.HashMap<>(body(id(), id(), "5.00"));
        forged.put("initiatedBy", bob.toString()); // a client trying to act in bob's name

        String transferId = createAs(aliceToken, id(), forged);

        assertThat(jdbc.queryForObject("select initiated_by from transfer where id = ?::uuid", UUID.class, transferId)).isEqualTo(alice);
    }

    @Test
    void theLedgerIsCalledAsTheServiceOnBehalfOfTheTokenSubject() {
        String from = id();
        createAs(aliceToken, id(), body(from, id(), "5.00"));
        LedgerStub.executes(UUID.randomUUID());

        processor.processDue();

        LedgerStub.SERVER.verify(postRequestedFor(urlEqualTo(LedgerStub.PATH))
                .withHeader("Authorization", WireMock.equalTo("Bearer " + TestSecurity.SERVICE_TOKEN))
                .withRequestBody(equalToJson("{\"initiatedBy\":\"" + alice + "\",\"fromAccountId\":\"" + from + "\"}", true, true)));
    }

    // ================================================================= BOLA on transfers

    @Test
    void aCustomerCannotReadSomeoneElsesTransferAndCannotTellItExists() {
        String alices = createAs(aliceToken, id(), body(id(), id(), "5.00"));
        String nonexistent = id();

        var foreign = as(bobToken).get("/api/v1/transfers/{id}", alices).then().statusCode(404).contentType(PROBLEM).extract();
        var missing = as(bobToken).get("/api/v1/transfers/{id}", nonexistent).then().statusCode(404).contentType(PROBLEM).extract();

        assertThat(foreign.<String>path("type")).isEqualTo(missing.<String>path("type"));
        assertThat(foreign.<String>path("title")).isEqualTo(missing.<String>path("title"));
        assertThat(foreign.<String>path("detail").replace(alices, "X")).isEqualTo(missing.<String>path("detail").replace(nonexistent, "X"));

        as(aliceToken).get("/api/v1/transfers/{id}", alices).then().statusCode(200).body("id", equalTo(alices));
        as(adminToken).get("/api/v1/transfers/{id}", alices).then().statusCode(200);
    }

    // ================================================================= idempotency is per user

    @Test
    void anotherUsersIdenticalKeyNeverReturnsSomeoneElsesTransfer() {
        String key = id();
        var payload = body(id(), id(), "10.00");
        String alices = createAs(aliceToken, key, payload);

        // same key, same body: bob must get HIS OWN new transfer (202), not alice's (200 with her data)
        String bobs = createAs(bobToken, key, payload);
        assertThat(bobs).isNotEqualTo(alices);

        // alice's retry still finds alice's transfer, untouched
        as(aliceToken).header("Idempotency-Key", key).body(payload).post("/api/v1/transfers").then()
                .statusCode(200).body("id", equalTo(alices));
        assertThat(jdbc.queryForObject("select count(*) from transfer where idempotency_key = ?::uuid", Integer.class, key)).isEqualTo(2);
    }

    @Test
    void anotherUsersKeyNeverCausesAConflictThatWouldRevealItWasUsed() {
        String key = id();
        createAs(aliceToken, key, body(id(), id(), "10.00"));

        // bob has never used this key, so a different body is simply a new request: 202, not 409
        createAs(bobToken, key, body(id(), id(), "99.00"));

        // ...whereas bob reusing HIS OWN key with a different body is a genuine conflict
        as(bobToken).header("Idempotency-Key", key).body(body(id(), id(), "1.00")).post("/api/v1/transfers").then().statusCode(409);
    }

    // ================================================================= what the ledger says about ownership

    @Test
    void whenTheLedgerSaysTheSourceIsNotTheirsTheTransferFailsAsNotAuthorizedAndIsAnnounced() {
        String transferId = createAs(aliceToken, id(), body(id(), id(), "5.00"));
        LedgerStub.refuses(403, "not-account-owner");

        processor.processDue();

        as(aliceToken).get("/api/v1/transfers/{id}", transferId).then().statusCode(200)
                .body("status", equalTo("FAILED")).body("failureCode", equalTo("NOT_AUTHORIZED"));
        assertThat(jdbc.queryForObject("select payload from outbox_event where aggregate_id = ?::uuid", String.class, transferId))
                .contains("\"eventType\":\"TransferFailed\"").contains("NOT_AUTHORIZED");
    }

    @Test
    void ifTheLedgerForbidsTheServiceItselfTheCustomersTransferStaysPendingNeverFailed() {
        String transferId = createAs(aliceToken, id(), body(id(), id(), "5.00"));
        LedgerStub.refuses(403, "forbidden"); // our own role is missing: a deployment bug, not the customer's fault

        processor.processDue();

        as(aliceToken).get("/api/v1/transfers/{id}", transferId).then().body("status", equalTo("PENDING"));
    }

    // ================================================================= audit

    private ListAppender<ILoggingEvent> audit;
    private Logger auditLogger;

    @BeforeEach
    void captureAudit() {
        auditLogger = (Logger) LoggerFactory.getLogger("nextbank.audit");
        audit = new ListAppender<>();
        audit.start();
        auditLogger.addAppender(audit);
        auditLogger.setLevel(Level.INFO);
    }

    @AfterEach
    void releaseAudit() {
        auditLogger.detachAppender(audit);
    }

    @Test
    void securityDecisionsAreAuditedWithIdentifiersAndNeverWithTokens() {
        String alices = createAs(aliceToken, id(), body(id(), id(), "5.00"));
        as(bobToken).get("/api/v1/transfers/{id}", alices).then().statusCode(404);
        as(adminToken).header("Idempotency-Key", id()).body(body(id(), id(), "1.00")).post("/api/v1/transfers").then().statusCode(403);

        List<String> lines = audit.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines).anyMatch(l -> l.contains("outcome=ALLOWED") && l.contains("action=transfer.initiate") && l.contains(alice.toString()));
        assertThat(lines).anyMatch(l -> l.contains("outcome=DENIED") && l.contains("action=transfer.read") && l.contains(bob.toString()));
        // the admin was refused by the URL role rule before any use case ran: audited at the HTTP layer
        assertThat(lines).anyMatch(l -> l.contains("outcome=DENIED") && l.contains("action=http.authorize") && l.contains("method=POST"));
        assertThat(lines).noneMatch(l -> l.contains("eyJ") || l.toLowerCase().contains("bearer"));
    }
}
