package com.nextbank.transfer;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Listing transfers: newest first, only your own (an operator sees everyone's), stable pages. */
class TransferListApiIntegrationTest extends AbstractIntegrationTest {

    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final String aliceToken = TestJwt.customer(alice);
    final String bobToken = TestJwt.customer(bob);
    final String adminToken = TestJwt.admin();

    private RequestSpecification as(String token) {
        RequestSpecification spec = given().port(port).contentType(ContentType.JSON);
        return token == null ? spec : spec.header("Authorization", "Bearer " + token);
    }

    private String transfer(String token, String amount) {
        return as(token).header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("fromAccountId", UUID.randomUUID().toString(), "toAccountId", UUID.randomUUID().toString(),
                        "amount", Map.of("amount", amount, "currency", "EUR")))
                .post("/api/v1/transfers").then().statusCode(202).extract().path("id");
    }

    @Test
    void aCustomerSeesOnlyTheirOwnTransfersNewestFirst() {
        String a1 = transfer(aliceToken, "10.00"), a2 = transfer(aliceToken, "20.00"), a3 = transfer(aliceToken, "30.00");
        String b1 = transfer(bobToken, "40.00");

        List<String> ids = as(aliceToken).get("/api/v1/transfers").then().statusCode(200).body("items", hasSize(3))
                .extract().path("items.id");

        assertThat(ids).containsExactly(a3, a2, a1).doesNotContain(b1);
        as(bobToken).get("/api/v1/transfers").then().body("items.id", org.hamcrest.Matchers.contains(b1));
    }

    @Test
    void theListShowsTheStateOfEachTransfer() {
        transfer(aliceToken, "10.00");
        as(aliceToken).get("/api/v1/transfers").then().statusCode(200)
                .body("items[0].status", org.hamcrest.Matchers.equalTo("PENDING"),
                        "items[0].amount.amount", org.hamcrest.Matchers.equalTo("10.00"));
    }

    @Test
    void askingForSomeoneElsesTransfersIsRefused() {
        transfer(bobToken, "10.00");
        as(aliceToken).queryParam("initiatedBy", bob).get("/api/v1/transfers").then().statusCode(403);
        as(aliceToken).queryParam("initiatedBy", alice).get("/api/v1/transfers").then().statusCode(200);
    }

    @Test
    void anOperatorSeesEveryoneAndCanFilter() {
        String a = transfer(aliceToken, "10.00"), b = transfer(bobToken, "20.00");
        List<String> all = as(adminToken).get("/api/v1/transfers").then().statusCode(200).extract().path("items.id");
        assertThat(all).contains(a, b);
        as(adminToken).queryParam("initiatedBy", bob).get("/api/v1/transfers").then()
                .body("items.id", org.hamcrest.Matchers.contains(b));
    }

    @Test
    void pagesAreCompleteStableAndWithoutDuplicatesEvenWhenNewTransfersArriveMeanwhile() {
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            created.add(transfer(aliceToken, "1.0" + i));
        }
        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            var spec = as(aliceToken).queryParam("limit", 2);
            if (cursor != null) {
                spec = spec.queryParam("cursor", cursor);
            }
            var response = spec.get("/api/v1/transfers").then().statusCode(200).extract();
            seen.addAll(response.path("items.id"));
            if (pages == 0) {
                transfer(aliceToken, "9.99"); // a newer transfer must not shift or duplicate the older pages
            }
            cursor = response.path("nextCursor");
            pages++;
        } while (cursor != null && pages < 10);
        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactlyInAnyOrderElementsOf(created).doesNotHaveDuplicates();
    }

    @Test
    void limitsCursorsAndCredentialsAreValidated() {
        as(aliceToken).queryParam("limit", 0).get("/api/v1/transfers").then().statusCode(400);
        as(aliceToken).queryParam("limit", 101).get("/api/v1/transfers").then().statusCode(400);
        as(aliceToken).queryParam("cursor", "garbage").get("/api/v1/transfers").then().statusCode(400);
        as(null).get("/api/v1/transfers").then().statusCode(401);
        as(TestJwt.service()).get("/api/v1/transfers").then().statusCode(401); // wrong audience
    }
}
