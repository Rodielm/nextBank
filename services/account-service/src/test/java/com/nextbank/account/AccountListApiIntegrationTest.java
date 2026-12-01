package com.nextbank.account;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Listing accounts: a customer sees exactly their own, an operator must name a customer, and pages are stable. */
class AccountListApiIntegrationTest extends AbstractApiTest {

    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final String aliceToken = TestJwt.customer(alice);
    final String bobToken = TestJwt.customer(bob);
    final String adminToken = TestJwt.admin();

    private RequestSpecification as(String token) {
        RequestSpecification spec = given().port(port).contentType(ContentType.JSON);
        return token == null ? spec : spec.header("Authorization", "Bearer " + token);
    }

    private String open(UUID customer) {
        return as(adminToken).body(Map.of("customerId", customer.toString(), "currency", "EUR"))
                .post("/api/v1/accounts").then().statusCode(201).extract().path("id");
    }

    @Test
    void aCustomerSeesExactlyTheirOwnAccountsWithBalanceReservedAndAvailable() {
        String a1 = open(alice), a2 = open(alice), b1 = open(bob);
        as(adminToken).header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("amount", Map.of("amount", "50.00", "currency", "EUR"))).post("/api/v1/accounts/{id}/fundings", a1)
                .then().statusCode(201);

        List<String> ids = as(aliceToken).get("/api/v1/accounts").then().statusCode(200).body("items", hasSize(2))
                .extract().path("items.id");

        assertThat(ids).containsExactlyInAnyOrder(a1, a2).doesNotContain(b1);
        as(aliceToken).get("/api/v1/accounts").then().body("items.find { it.id == '" + a1 + "' }.balance.amount", equalTo("50.00"),
                "items.find { it.id == '" + a1 + "' }.reserved.amount", equalTo("0.00"),
                "items.find { it.id == '" + a1 + "' }.available.amount", equalTo("50.00"));
        as(bobToken).get("/api/v1/accounts").then().body("items.id", org.hamcrest.Matchers.contains(b1));
    }

    @Test
    void aCustomerWithNoAccountsGetsAnEmptyPage() {
        as(TestJwt.customer(UUID.randomUUID())).get("/api/v1/accounts").then().statusCode(200).body("items", hasSize(0));
    }

    @Test
    void askingForSomeoneElsesAccountsIsRefusedNotAnsweredWithAnEmptyList() {
        open(bob);
        as(aliceToken).queryParam("customerId", bob).get("/api/v1/accounts").then().statusCode(403);
        as(aliceToken).queryParam("customerId", alice).get("/api/v1/accounts").then().statusCode(200);
    }

    @Test
    void aCursorPointingAtSomeoneElsesAccountLeaksNothing() {
        String foreign = open(bob);
        open(alice);
        as(aliceToken).queryParam("after", foreign).get("/api/v1/accounts").then().statusCode(200)
                .body("items.id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(foreign)));
    }

    @Test
    void anOperatorMustNameTheCustomer() {
        String a = open(alice);
        open(bob);
        as(adminToken).get("/api/v1/accounts").then().statusCode(400);
        as(adminToken).queryParam("customerId", alice).get("/api/v1/accounts").then().statusCode(200)
                .body("items.id", org.hamcrest.Matchers.contains(a));
    }

    @Test
    void pagesAreStableCompleteAndWithoutDuplicates() {
        UUID carol = UUID.randomUUID();
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            created.add(open(carol));
        }
        String token = TestJwt.customer(carol);
        List<String> seen = new ArrayList<>();
        String after = null;
        int pages = 0;
        do {
            var spec = as(token).queryParam("limit", 2);
            if (after != null) {
                spec = spec.queryParam("after", after);
            }
            var response = spec.get("/api/v1/accounts").then().statusCode(200).extract();
            seen.addAll(response.path("items.id"));
            after = response.path("next");
            pages++;
        } while (after != null && pages < 10);
        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactlyInAnyOrderElementsOf(created).doesNotHaveDuplicates().isSorted();
    }

    @Test
    void limitsAndCredentialsAreValidated() {
        as(aliceToken).queryParam("limit", 0).get("/api/v1/accounts").then().statusCode(400);
        as(aliceToken).queryParam("limit", 101).get("/api/v1/accounts").then().statusCode(400);
        as(aliceToken).queryParam("after", "not-a-uuid").get("/api/v1/accounts").then().statusCode(400);
        as(null).get("/api/v1/accounts").then().statusCode(401);
        as(TestJwt.service()).get("/api/v1/accounts").then().statusCode(403);
    }
}
