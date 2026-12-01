package com.nextbank.account;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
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

/** Authentication, role-based access, object-level authorisation (BOLA) and service-to-service auth. */
class SecurityApiIntegrationTest extends AbstractApiTest {

    static final String PROBLEM = "application/problem+json";
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final String aliceToken = TestJwt.customer(alice);
    final String bobToken = TestJwt.customer(bob);
    final String adminToken = TestJwt.admin();
    final String serviceToken = TestJwt.service();

    private RequestSpecification as(String token) {
        RequestSpecification spec = given().port(port).contentType(ContentType.JSON);
        return token == null ? spec : spec.header("Authorization", "Bearer " + token);
    }

    private static Map<String, Object> money(String amount) {
        return Map.of("amount", amount, "currency", "EUR");
    }

    private String openFor(UUID customer, String token) {
        return as(token).body(Map.of("customerId", customer.toString(), "currency", "EUR"))
                .post("/api/v1/accounts").then().statusCode(201).extract().path("id");
    }

    private void fund(String accountId, String amount) {
        as(adminToken).header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("amount", money(amount))).post("/api/v1/accounts/{id}/fundings", accountId)
                .then().statusCode(201);
    }

    private ValidatableResponse ledgerTransfer(String from, String to, String amount, UUID initiator, UUID transferId) {
        return as(serviceToken).body(Map.of("transferId", transferId.toString(), "initiatedBy", initiator.toString(),
                "fromAccountId", from, "toAccountId", to, "amount", money(amount)))
                .post("/internal/v1/ledger/transfers").then();
    }

    // ================================================================= authentication

    static List<String> rejectedTokens() {
        return List.of(
                "no token",
                "garbage",
                "expired",
                "not yet valid",
                "wrong audience",
                "audience of another service",
                "wrong issuer",
                "signed with another key",
                "unsigned (alg none)");
    }

    private static String tokenFor(String kind) {
        UUID sub = UUID.randomUUID();
        var t = TestJwt.token().subject(sub).roles("customer", "admin");
        return switch (kind) {
            case "no token" -> null;
            case "garbage" -> "not.a.jwt";
            case "expired" -> t.lifetime(Duration.ofSeconds(-120)).sign();
            case "not yet valid" -> t.notBefore(Instant.now().plus(Duration.ofHours(1))).sign();
            case "wrong audience" -> t.audience("somebody-else").sign();
            case "audience of another service" -> t.audience("transfer-service").sign();
            case "wrong issuer" -> t.issuer("http://evil.example/realms/nextbank").sign();
            case "signed with another key" -> t.signedWithWrongKey().sign();
            case "unsigned (alg none)" -> t.unsigned();
            default -> throw new IllegalArgumentException(kind);
        };
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedTokens")
    void everyInvalidTokenIsRejectedWith401AndNeverReasonsAboutWhy(String kind) {
        as(tokenFor(kind)).get("/api/v1/accounts/{id}", UUID.randomUUID()).then()
                .statusCode(401)
                .contentType(PROBLEM)
                .header("WWW-Authenticate", containsString("Bearer"))
                .body("type", equalTo("urn:nextbank:problem:unauthenticated"))
                .body("detail", equalTo("A valid bearer access token is required."))
                .body("correlationId", notNullValue());
    }

    @Test
    void aValidTokenIsAcceptedSoTheRejectionsAboveAreNotJustMisconfiguration() {
        as(adminToken).get("/api/v1/accounts/{id}", UUID.randomUUID()).then().statusCode(404);
    }

    @Test
    void unauthenticatedProbingOfUnknownPathsRevealsNothing() {
        as(null).get("/api/v1/does-not-exist").then().statusCode(401);
        as(null).get("/admin").then().statusCode(401);
        as(adminToken).get("/api/v1/does-not-exist").then().statusCode(404);
    }

    @Test
    void onlyHealthAndApiDocsArePublic() {
        as(null).get("/actuator/health").then().statusCode(200);
        as(null).get("/v3/api-docs").then().statusCode(200);
        as(null).get("/actuator/env").then().statusCode(401);
        as(adminToken).get("/actuator/env").then().statusCode(403); // not exposed AND denied by the fail-closed rule
    }

    @Test
    void responsesCarrySecurityHeaders() {
        as(adminToken).get("/api/v1/accounts/{id}", UUID.randomUUID()).then()
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", containsString("no-store"))
                .header("X-Frame-Options", notNullValue());
    }

    @Test
    void aValidTokenWhoseSubjectIsNotAnIdentifierIsForbiddenNotCrashed() {
        String token = TestJwt.token().rawSubject("not-a-uuid").roles("customer").sign();
        as(token).get("/api/v1/accounts/{id}", UUID.randomUUID()).then().statusCode(403).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:forbidden"));
    }

    // ================================================================= role-based access

    @Test
    void aCustomerOpensAccountsForThemselvesOnly() {
        openFor(alice, aliceToken);
        as(aliceToken).body(Map.of("customerId", bob.toString(), "currency", "EUR")).post("/api/v1/accounts")
                .then().statusCode(403).contentType(PROBLEM).body("type", equalTo("urn:nextbank:problem:forbidden"));
        assertThat(jdbc.queryForObject("select count(*) from account where customer_id = ?", Integer.class, bob)).isZero();
    }

    @Test
    void anAdminMayOpenAnAccountForAnyCustomer() {
        openFor(bob, adminToken);
    }

    @Test
    void creatingMoneyIsAdminOnly() {
        String account = openFor(alice, aliceToken);
        as(aliceToken).header("Idempotency-Key", UUID.randomUUID().toString()).body(Map.of("amount", money("999.00")))
                .post("/api/v1/accounts/{id}/fundings", account).then().statusCode(403);
        assertThat(jdbc.queryForObject("select balance from account where id = ?::uuid", java.math.BigDecimal.class, account))
                .isEqualByComparingTo("0");
        fund(account, "10.00"); // the admin can
    }

    @Test
    void administrativeOperationsAreAdminOnly() {
        String account = openFor(alice, aliceToken);
        for (String action : new String[] {"freeze", "unfreeze", "close"}) {
            as(aliceToken).post("/api/v1/admin/accounts/{id}/" + action, account).then().statusCode(403);
        }
        as(adminToken).post("/api/v1/admin/accounts/{id}/freeze", account).then().statusCode(200).body("status", equalTo("FROZEN"));
        as(adminToken).post("/api/v1/admin/accounts/{id}/unfreeze", account).then().statusCode(200).body("status", equalTo("OPEN"));
        as(adminToken).post("/api/v1/admin/accounts/{id}/close", account).then().statusCode(200).body("status", equalTo("CLOSED"));
    }

    @Test
    void theInternalLedgerIsReachableOnlyByServiceIdentities() {
        String from = openFor(alice, aliceToken), to = openFor(bob, bobToken);
        fund(from, "50.00");
        var body = Map.of("transferId", UUID.randomUUID().toString(), "initiatedBy", alice.toString(),
                "fromAccountId", from, "toAccountId", to, "amount", money("5.00"));
        for (String token : new String[] {aliceToken, adminToken}) {
            as(token).body(body).post("/internal/v1/ledger/transfers").then().statusCode(403);
        }
        as(null).body(body).post("/internal/v1/ledger/transfers").then().statusCode(401);
        as(serviceToken).body(body).post("/internal/v1/ledger/transfers").then().statusCode(201);
    }

    @Test
    void aServiceTokenCannotUseTheCustomerApi() {
        as(serviceToken).get("/api/v1/accounts/{id}", UUID.randomUUID()).then().statusCode(403);
        as(serviceToken).body(Map.of("customerId", alice.toString(), "currency", "EUR")).post("/api/v1/accounts").then().statusCode(403);
    }

    @Test
    void unknownOrMissingRolesGrantNothing() {
        String noRoles = TestJwt.token().subject(alice).sign();
        String strangeRole = TestJwt.token().subject(alice).roles("superuser", "root").sign();
        for (String token : new String[] {noRoles, strangeRole}) {
            as(token).get("/api/v1/accounts/{id}", UUID.randomUUID()).then().statusCode(403);
            as(token).body(Map.of("customerId", alice.toString(), "currency", "EUR")).post("/api/v1/accounts").then().statusCode(403);
            as(token).post("/api/v1/admin/accounts/{id}/freeze", UUID.randomUUID()).then().statusCode(403);
            as(token).body("{}").post("/internal/v1/ledger/transfers").then().statusCode(403);
        }
    }

    // ================================================================= BOLA: one customer vs another's data

    @Test
    void aCustomerCannotReadSomeoneElsesAccountAndCannotTellItExists() {
        String alices = openFor(alice, aliceToken);
        String nonexistent = UUID.randomUUID().toString();

        var foreign = as(bobToken).get("/api/v1/accounts/{id}", alices).then().statusCode(404).contentType(PROBLEM).extract();
        var missing = as(bobToken).get("/api/v1/accounts/{id}", nonexistent).then().statusCode(404).contentType(PROBLEM).extract();

        // the two answers are indistinguishable: same status, type and title (only the echoed id differs)
        assertThat(foreign.<String>path("type")).isEqualTo(missing.<String>path("type"));
        assertThat(foreign.<String>path("title")).isEqualTo(missing.<String>path("title"));
        assertThat(foreign.<Integer>path("status")).isEqualTo(missing.<Integer>path("status"));
        assertThat(foreign.<String>path("detail").replace(alices, "X")).isEqualTo(missing.<String>path("detail").replace(nonexistent, "X"));

        as(aliceToken).get("/api/v1/accounts/{id}", alices).then().statusCode(200).body("id", equalTo(alices));
        as(adminToken).get("/api/v1/accounts/{id}", alices).then().statusCode(200);
    }

    @Test
    void aCustomerCannotReadSomeoneElsesTransactionHistory() {
        String alices = openFor(alice, aliceToken);
        fund(alices, "25.00");

        as(bobToken).get("/api/v1/accounts/{id}/transactions", alices).then().statusCode(404);
        as(aliceToken).get("/api/v1/accounts/{id}/transactions", alices).then().statusCode(200)
                .body("items[0].amount.amount", equalTo("25.00"));
        as(adminToken).get("/api/v1/accounts/{id}/transactions", alices).then().statusCode(200);
    }

    @Test
    void changingTheIdInTheUrlNeverYieldsAnotherCustomersData() {
        String alices = openFor(alice, aliceToken);
        String bobs = openFor(bob, bobToken);
        as(aliceToken).get("/api/v1/accounts/{id}", bobs).then().statusCode(404).body(not(containsString(bob.toString())));
        as(bobToken).get("/api/v1/accounts/{id}", alices).then().statusCode(404).body(not(containsString(alice.toString())));
    }

    // ================================================================= ledger: ownership of the SOURCE account

    @Test
    void theLedgerRefusesToMoveMoneyOutOfAnAccountTheInitiatorDoesNotOwn() {
        String alices = openFor(alice, aliceToken), bobs = openFor(bob, bobToken);
        fund(alices, "100.00");

        // bob (via a correct, authenticated Transfer Service) tries to drain alice's account into his own
        ledgerTransfer(alices, bobs, "100.00", bob, UUID.randomUUID()).statusCode(403)
                .contentType(PROBLEM).body("type", equalTo("urn:nextbank:problem:not-account-owner"));

        assertThat(jdbc.queryForObject("select balance from account where id = ?::uuid", java.math.BigDecimal.class, alices))
                .isEqualByComparingTo("100.00");
        assertThat(jdbc.queryForObject("select balance from account where id = ?::uuid", java.math.BigDecimal.class, bobs))
                .isEqualByComparingTo("0");
    }

    @Test
    void anUnknownSourceAccountGivesTheSameAnswerAsSomeoneElsesAccount() {
        String alices = openFor(alice, aliceToken), bobs = openFor(bob, bobToken);
        var someoneElses = ledgerTransfer(alices, bobs, "1.00", bob, UUID.randomUUID()).statusCode(403).extract();
        var missing = ledgerTransfer(UUID.randomUUID().toString(), bobs, "1.00", bob, UUID.randomUUID()).statusCode(403).extract();
        assertThat(someoneElses.<String>path("type")).isEqualTo(missing.<String>path("type"));
        assertThat(someoneElses.<String>path("detail")).isEqualTo(missing.<String>path("detail"));
    }

    @Test
    void theOwnerCanTransferAndAReplayWorksButOnlyForTheSameInitiator() {
        String alices = openFor(alice, aliceToken), bobs = openFor(bob, bobToken);
        fund(alices, "100.00");
        UUID transferId = UUID.randomUUID();

        ledgerTransfer(alices, bobs, "30.00", alice, transferId).statusCode(201);
        ledgerTransfer(alices, bobs, "30.00", alice, transferId).statusCode(200);
        // someone else cannot "replay" it to read its result: ownership is checked before idempotency
        ledgerTransfer(alices, bobs, "30.00", bob, transferId).statusCode(403);
    }

    // ================================================================= audit trail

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

    private List<String> auditLines() {
        return audit.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void securityDecisionsAreAuditedWithIdentifiersAndNeverWithTokens() {
        String alices = openFor(alice, aliceToken);
        as(bobToken).get("/api/v1/accounts/{id}", alices).then().statusCode(404);        // denied
        as(aliceToken).header("Idempotency-Key", UUID.randomUUID().toString()).body(Map.of("amount", money("1.00")))
                .post("/api/v1/accounts/{id}/fundings", alices).then().statusCode(403);  // denied by role
        fund(alices, "5.00");                                                              // allowed

        List<String> lines = auditLines();
        assertThat(lines).anyMatch(l -> l.contains("outcome=ALLOWED") && l.contains("action=account.open") && l.contains(alice.toString()));
        assertThat(lines).anyMatch(l -> l.contains("outcome=DENIED") && l.contains("action=account.access") && l.contains(bob.toString()));
        assertThat(lines).anyMatch(l -> l.contains("outcome=ALLOWED") && l.contains("action=account.fund"));
        // the role rule on the URL denied alice's funding BEFORE any use case ran, and that is audited too
        assertThat(lines).anyMatch(l -> l.contains("outcome=DENIED") && l.contains("action=http.authorize") && l.contains(alice.toString()) && l.contains("/fundings"));
        as(null).get("/api/v1/accounts/{id}", alices).then().statusCode(401);
        assertThat(auditLines()).anyMatch(l -> l.contains("action=http.authenticate") && l.contains("path=/api/v1/accounts/"));
        assertThat(lines).noneMatch(l -> l.contains("eyJ") || l.toLowerCase().contains("bearer"));
    }
}
