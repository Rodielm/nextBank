package com.nextbank.customer;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service against a REAL identity provider and the realm the project ships: proves the realm (audience mapper,
 * roles) and this service agree, which the locally-signed tokens of the other tests cannot.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeycloakIntegrationTest {

    @DynamicPropertySource
    static void identityProvider(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", KeycloakContainer::issuer);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    private RequestSpecification as(String token) {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + token);
    }

    @Test
    void aRealCustomerTokenRegistersTheProfileOfItsOwnSubject() {
        String alice = KeycloakContainer.user("alice");
        UUID aliceId = KeycloakContainer.subjectOf(alice);
        as(alice).body(Map.of("fullName", "Alice Example", "email", "alice.kc@example.test")).put("/api/v1/customers/me")
                .then().statusCode(200).body("id", equalTo(aliceId.toString()));
        as(alice).get("/api/v1/customers/me").then().statusCode(200).body("email", equalTo("alice.kc@example.test"));
        as(alice).get("/api/v1/admin/customers").then().statusCode(403);
    }

    @Test
    void aRealOperatorTokenReadsProfilesButHasNoneOfItsOwn() {
        String bob = KeycloakContainer.user("bob");
        UUID bobId = KeycloakContainer.subjectOf(bob);
        as(bob).body(Map.of("fullName", "Bob Example", "email", "bob.kc@example.test")).put("/api/v1/customers/me")
                .then().statusCode(200);
        String ops = KeycloakContainer.user("ops");
        as(ops).get("/api/v1/admin/customers/{id}", bobId).then().statusCode(200).body("id", equalTo(bobId.toString()));
        as(ops).get("/api/v1/customers/me").then().statusCode(403);
    }

    @Test
    void theTransferServiceAccountTokenIsUselessHere() {
        String service = KeycloakContainer.service();
        as(service).get("/api/v1/customers/me").then().statusCode(401);
        String claims = new String(java.util.Base64.getUrlDecoder().decode(service.split("\\.")[1]));
        assertThat(claims).doesNotContain("customer-service");
    }
}
