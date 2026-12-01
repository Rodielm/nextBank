package com.nextbank.account;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service against a REAL identity provider: the production decoder path (OIDC discovery, JWKS, issuer and
 * audience) and the project's own realm. This is what proves that the realm template and the services agree.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeycloakIntegrationTest {

    @DynamicPropertySource
    static void identityProvider(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", KeycloakContainer::issuer);
    }

    @LocalServerPort int port;

    final String alice = KeycloakContainer.user("alice");
    final String bob = KeycloakContainer.user("bob");
    final String ops = KeycloakContainer.user("ops");
    final String service = KeycloakContainer.service();
    final UUID aliceId = KeycloakContainer.subjectOf(alice);
    final UUID bobId = KeycloakContainer.subjectOf(bob);

    private RequestSpecification as(String token) {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + token);
    }

    private String open(String token, UUID customer) {
        return as(token).body(Map.of("customerId", customer.toString(), "currency", "EUR")).post("/api/v1/accounts")
                .then().statusCode(201).extract().path("id");
    }

    @Test
    void realTokensFromTheShippedRealmAreAcceptedWithTheRightIdentityAndRoles() {
        String account = open(alice, aliceId);
        as(alice).get("/api/v1/accounts/{id}", account).then().statusCode(200)
                .body("customerId", equalTo(aliceId.toString()));
        as(ops).get("/api/v1/accounts/{id}", account).then().statusCode(200);
    }

    @Test
    void aCustomerCannotActForAnotherCustomerOrReadTheirAccounts() {
        as(alice).body(Map.of("customerId", bobId.toString(), "currency", "EUR")).post("/api/v1/accounts").then().statusCode(403);
        String bobs = open(bob, bobId);
        as(alice).get("/api/v1/accounts/{id}", bobs).then().statusCode(404);
    }

    @Test
    void onlyTheOperatorCanCreateMoney() {
        String account = open(alice, aliceId);
        var funding = Map.of("amount", Map.of("amount", "25.00", "currency", "EUR"));
        as(alice).header("Idempotency-Key", UUID.randomUUID().toString()).body(funding)
                .post("/api/v1/accounts/{id}/fundings", account).then().statusCode(403);
        as(ops).header("Idempotency-Key", UUID.randomUUID().toString()).body(funding)
                .post("/api/v1/accounts/{id}/fundings", account).then().statusCode(201);
        as(alice).get("/api/v1/accounts/{id}", account).then().body("balance.amount", equalTo("25.00"));
    }

    @Test
    void theTransferServiceAccountCanCallTheLedgerButNothingElse() {
        String from = open(alice, aliceId), to = open(bob, bobId);
        as(ops).header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("amount", Map.of("amount", "40.00", "currency", "EUR")))
                .post("/api/v1/accounts/{id}/fundings", from).then().statusCode(201);
        var transfer = Map.of("transferId", UUID.randomUUID().toString(), "initiatedBy", aliceId.toString(),
                "fromAccountId", from, "toAccountId", to, "amount", Map.of("amount", "15.00", "currency", "EUR"));

        as(service).body(transfer).post("/internal/v1/ledger/transfers").then().statusCode(201);
        as(alice).body(transfer).post("/internal/v1/ledger/transfers").then().statusCode(403);
        as(ops).body(transfer).post("/internal/v1/ledger/transfers").then().statusCode(403);
        as(service).get("/api/v1/accounts/{id}", from).then().statusCode(403);

        as(bob).get("/api/v1/accounts/{id}", to).then().body("balance.amount", equalTo("15.00"));
    }

    @Test
    void theLedgerChecksTheOwnerEvenForAGenuineServiceToken() {
        String alices = open(alice, aliceId), bobs = open(bob, bobId);
        var steal = Map.of("transferId", UUID.randomUUID().toString(), "initiatedBy", bobId.toString(),
                "fromAccountId", alices, "toAccountId", bobs, "amount", Map.of("amount", "1.00", "currency", "EUR"));
        as(service).body(steal).post("/internal/v1/ledger/transfers").then().statusCode(403)
                .body("type", equalTo("urn:nextbank:problem:not-account-owner"));
    }

    @Test
    void theServiceAccountTokenIsScopedToTheLedgerAudienceOnly() {
        String[] parts = service.split("\\.");
        String claims = new String(java.util.Base64.getUrlDecoder().decode(parts[1]));
        assertThat(claims).contains("\"aud\":\"account-service\"").doesNotContain("transfer-service\"]");
    }
}
