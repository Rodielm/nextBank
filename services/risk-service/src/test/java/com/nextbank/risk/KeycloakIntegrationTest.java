package com.nextbank.risk;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A REAL identity provider and the realm the project ships: proves the realm and this service agree. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeycloakIntegrationTest {

    @DynamicPropertySource
    static void identityProvider(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", KeycloakContainer::issuer);
    }

    @LocalServerPort int port;

    private RequestSpecification as(String token) {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + token);
    }

    private static Map<String, Object> request() {
        return Map.of("transferId", UUID.randomUUID().toString(), "initiatedBy", UUID.randomUUID().toString(),
                "fromAccountId", UUID.randomUUID().toString(), "toAccountId", UUID.randomUUID().toString(),
                "amount", Map.of("amount", "42.00", "currency", "EUR"));
    }

    @Test
    void theRealRiskClientTokenIsAcceptedAndCarriesOnlyTheRiskAudience() {
        String token = KeycloakContainer.riskService();
        as(token).body(request()).post("/internal/v1/assessments").then().statusCode(201).body("decision", equalTo("APPROVED"));
        String claims = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertThat(claims).contains("\"aud\":\"risk-service\"").doesNotContain("account-service");
    }

    @Test
    void theLedgerTokenAndUserTokensAreUselessHere() {
        as(KeycloakContainer.service()).body(request()).post("/internal/v1/assessments").then().statusCode(401); // wrong audience
        as(KeycloakContainer.user("alice")).body(request()).post("/internal/v1/assessments").then().statusCode(401);
        as(KeycloakContainer.user("ops")).body(request()).post("/internal/v1/assessments").then().statusCode(401);
    }
}
