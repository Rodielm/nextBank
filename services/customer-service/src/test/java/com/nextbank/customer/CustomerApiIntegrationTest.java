package com.nextbank.customer;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The customer API against a real PostgreSQL, with tokens validated exactly as in production. */
class CustomerApiIntegrationTest extends AbstractApiTest {

    static final String PROBLEM = "application/problem+json";
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final String aliceToken = TestJwt.customer(alice);
    final String bobToken = TestJwt.customer(bob);
    final String adminToken = TestJwt.admin();

    @BeforeEach
    void clean() {
        jdbc.update("delete from outbox_event");
        jdbc.update("delete from customer");
    }

    private RequestSpecification as(String token) {
        RequestSpecification spec = given().port(port).contentType(ContentType.JSON);
        return token == null ? spec : spec.header("Authorization", "Bearer " + token);
    }

    private static Map<String, String> profile(String name, String email) {
        return Map.of("fullName", name, "email", email);
    }

    private int events(String type) {
        return jdbc.queryForObject("select count(*) from outbox_event where event_type = ?", Integer.class, type);
    }

    // ------------------------------------------------------------------ registration

    @Test
    void profileIsNotFoundUntilRegistered() {
        as(aliceToken).get("/api/v1/customers/me").then().statusCode(404).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:customer-not-found"));
    }

    @Test
    void registrationCreatesTheProfileForTheTokenSubjectAndEmitsOneEvent() {
        as(aliceToken).body(profile("Alice Example", "Alice@Example.test")).put("/api/v1/customers/me")
                .then().statusCode(200)
                .body("id", equalTo(alice.toString()), "fullName", equalTo("Alice Example"),
                        "email", equalTo("alice@example.test"), "status", equalTo("ACTIVE"));
        as(aliceToken).get("/api/v1/customers/me").then().statusCode(200).body("id", equalTo(alice.toString()));
        assertThat(events("CustomerRegistered")).isEqualTo(1);
    }

    @Test
    void registeredEventCarriesTheProfileAndTheStableEnvelope() {
        as(aliceToken).body(profile("Alice Example", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        String payload = jdbc.queryForObject("select payload from outbox_event", String.class);
        assertThat(payload).contains("\"eventType\":\"CustomerRegistered\"", "\"source\":\"customer-service\"",
                "\"customerId\":\"" + alice + "\"", "\"email\":\"alice@example.test\"");
    }

    @Test
    void repeatingTheSameRequestChangesNothingAndEmitsNothing() {
        for (int i = 0; i < 3; i++) {
            as(aliceToken).body(profile("Alice Example", "alice@example.test")).put("/api/v1/customers/me")
                    .then().statusCode(200);
        }
        assertThat(events("CustomerRegistered")).isEqualTo(1);
        assertThat(events("CustomerEmailChanged")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from customer", Integer.class)).isEqualTo(1);
    }

    @Test
    void changingTheEmailEmitsAnEmailChangedEventButChangingOnlyTheNameDoesNot() {
        as(aliceToken).body(profile("Alice Example", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        as(aliceToken).body(profile("Alice Smith", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        assertThat(events("CustomerEmailChanged")).isZero();
        as(aliceToken).body(profile("Alice Smith", "alice@new.test")).put("/api/v1/customers/me")
                .then().statusCode(200).body("email", equalTo("alice@new.test"));
        assertThat(events("CustomerEmailChanged")).isEqualTo(1);
    }

    @Test
    void anotherCustomerCannotTakeAnAddressAndTheAnswerDoesNotRevealWhoOwnsIt() {
        as(aliceToken).body(profile("Alice", "shared@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        as(bobToken).body(profile("Bob", "SHARED@example.test")).put("/api/v1/customers/me")
                .then().statusCode(409).contentType(PROBLEM)
                .body("type", equalTo("urn:nextbank:problem:email-unavailable"));
        assertThat(jdbc.queryForObject("select count(*) from customer", Integer.class)).isEqualTo(1);
        assertThat(events("CustomerRegistered")).as("a refused registration emits nothing").isEqualTo(1);
    }

    @Test
    void aFailedUpdateOfAnExistingProfileDoesNotEmitOrChangeAnything() {
        as(aliceToken).body(profile("Alice", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        as(bobToken).body(profile("Bob", "bob@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        as(bobToken).body(profile("Bob", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(409);
        as(bobToken).get("/api/v1/customers/me").then().body("email", equalTo("bob@example.test"));
        assertThat(events("CustomerEmailChanged")).isZero();
    }

    @Test
    void concurrentFirstRegistrationsOfTheSameUserCreateOneProfileAndOneEvent() throws Exception {
        for (int round = 0; round < 10; round++) {
            clean();
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                tasks.add(() -> as(aliceToken).body(profile("Alice Example", "alice@example.test"))
                        .put("/api/v1/customers/me").statusCode());
            }
            var results = ConcurrentRunner.runAll(8, tasks);
            assertThat(results).allMatch(ConcurrentRunner.Outcome::ok);
            assertThat(results).extracting(ConcurrentRunner.Outcome::value).containsOnly(200);
            assertThat(jdbc.queryForObject("select count(*) from customer", Integer.class)).isEqualTo(1);
            assertThat(events("CustomerRegistered")).as("round " + round).isEqualTo(1);
        }
    }

    @Test
    void concurrentRegistrationsOfTwoUsersWithTheSameAddressLetExactlyOneWin() throws Exception {
        for (int round = 0; round < 10; round++) {
            clean();
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String token = TestJwt.customer(UUID.randomUUID());
                tasks.add(() -> as(token).body(profile("Racer", "race@example.test")).put("/api/v1/customers/me").statusCode());
            }
            var results = ConcurrentRunner.runAll(8, tasks);
            assertThat(results).allMatch(ConcurrentRunner.Outcome::ok);
            assertThat(results).extracting(ConcurrentRunner.Outcome::value).containsOnly(200, 409);
            assertThat(results.stream().filter(r -> r.value() == 200).count()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from customer", Integer.class)).isEqualTo(1);
            assertThat(events("CustomerRegistered")).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ validation

    @Test
    void invalidBodiesAreRefusedWithProblemDocuments() {
        as(aliceToken).body(Map.of("email", "a@x.test")).put("/api/v1/customers/me")
                .then().statusCode(400).contentType(PROBLEM);
        as(aliceToken).body(profile("Alice", "not-an-email")).put("/api/v1/customers/me")
                .then().statusCode(422).contentType(PROBLEM).body("type", equalTo("urn:nextbank:problem:business-rule-violation"));
        as(aliceToken).body(profile("x".repeat(200), "a@x.test")).put("/api/v1/customers/me")
                .then().statusCode(400).contentType(PROBLEM);
        assertThat(jdbc.queryForObject("select count(*) from customer", Integer.class)).isZero();
    }

    @Test
    void sqlInjectionAttemptsAreStoredAsInertText() {
        as(aliceToken).body(profile("Robert'); drop table customer;--", "bob@example.test")).put("/api/v1/customers/me")
                .then().statusCode(200).body("fullName", equalTo("Robert'); drop table customer;--"));
        assertThat(jdbc.queryForObject("select count(*) from customer", Integer.class)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ authentication and roles

    @Test
    void requestsWithoutAValidTokenAreRefused() {
        as(null).get("/api/v1/customers/me").then().statusCode(401).contentType(PROBLEM);
        as(TestJwt.token().subject(alice).roles("customer").audience("account-service").sign())
                .get("/api/v1/customers/me").then().statusCode(401);
        as(TestJwt.token().subject(alice).roles("customer").signedWithWrongKey().sign())
                .get("/api/v1/customers/me").then().statusCode(401);
        as(TestJwt.token().subject(alice).roles("customer").unsigned()).get("/api/v1/customers/me").then().statusCode(401);
        as(TestJwt.token().subject(alice).roles("customer").lifetime(java.time.Duration.ofMinutes(-5)).sign())
                .get("/api/v1/customers/me").then().statusCode(401);
    }

    @Test
    void aTokenWithoutAKnownRoleGrantsNothing() {
        as(TestJwt.token().subject(alice).roles("ledger-client", "something-new").sign())
                .get("/api/v1/customers/me").then().statusCode(403);
    }

    @Test
    void anOperatorHasNoProfileOfTheirOwn() {
        as(adminToken).get("/api/v1/customers/me").then().statusCode(403);
        as(adminToken).body(profile("Ops", "ops@example.test")).put("/api/v1/customers/me").then().statusCode(403);
    }

    @Test
    void aCustomerCannotUseOperatorEndpoints() {
        as(aliceToken).body(profile("Alice", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        as(aliceToken).get("/api/v1/admin/customers").then().statusCode(403);
        as(aliceToken).get("/api/v1/admin/customers/{id}", alice).then().statusCode(403);
        as(aliceToken).post("/api/v1/admin/customers/{id}/block", alice).then().statusCode(403);
        as(aliceToken).get("/api/v1/customers/me").then().body("status", equalTo("ACTIVE"));
    }

    @Test
    void unknownPathsAreDeniedByDefault() {
        as(adminToken).get("/api/v1/customers/" + alice).then().statusCode(403);
        as(aliceToken).get("/internal/v1/anything").then().statusCode(403);
    }

    // ------------------------------------------------------------------ operator

    @Test
    void operatorReadsAnyProfileAndListsWithKeysetPagination() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.randomUUID();
            ids.add(id);
            as(TestJwt.customer(id)).body(profile("Customer " + i, "c" + i + "@example.test")).put("/api/v1/customers/me")
                    .then().statusCode(200);
        }
        as(adminToken).get("/api/v1/admin/customers/{id}", ids.get(0)).then().statusCode(200)
                .body("id", equalTo(ids.get(0).toString()));
        as(adminToken).get("/api/v1/admin/customers/{id}", UUID.randomUUID()).then().statusCode(404);

        List<String> seen = new ArrayList<>();
        String after = null;
        int pages = 0;
        do {
            var spec = as(adminToken).queryParam("limit", 2);
            if (after != null) {
                spec = spec.queryParam("after", after);
            }
            var body = spec.get("/api/v1/admin/customers").then().statusCode(200).extract();
            seen.addAll(body.path("items.id"));
            after = body.path("next");
            pages++;
        } while (after != null && pages < 10);
        assertThat(pages).isEqualTo(3);
        assertThat(seen).hasSize(5).doesNotHaveDuplicates().isSorted();
        as(adminToken).queryParam("limit", 0).get("/api/v1/admin/customers").then().statusCode(400);
        as(adminToken).queryParam("limit", 101).get("/api/v1/admin/customers").then().statusCode(400);
    }

    @Test
    void blockingIsIdempotentAndStopsProfileChangesUntilUnblocked() {
        as(aliceToken).body(profile("Alice", "alice@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        for (int i = 0; i < 2; i++) {
            as(adminToken).post("/api/v1/admin/customers/{id}/block", alice).then().statusCode(200).body("status", equalTo("BLOCKED"));
        }
        as(aliceToken).get("/api/v1/customers/me").then().statusCode(200).body("status", equalTo("BLOCKED"));
        as(aliceToken).body(profile("Alice", "other@example.test")).put("/api/v1/customers/me")
                .then().statusCode(409).body("type", equalTo("urn:nextbank:problem:customer-blocked"));
        // one event per real change: the repeated block above announced nothing the second time
        assertThat(events("CustomerBlocked")).isEqualTo(1);
        as(adminToken).post("/api/v1/admin/customers/{id}/unblock", alice).then().statusCode(200).body("status", equalTo("ACTIVE"));
        as(adminToken).post("/api/v1/admin/customers/{id}/unblock", alice).then().statusCode(200);
        assertThat(events("CustomerUnblocked")).isEqualTo(1);
        as(aliceToken).body(profile("Alice", "other@example.test")).put("/api/v1/customers/me").then().statusCode(200);
        as(adminToken).post("/api/v1/admin/customers/{id}/block", UUID.randomUUID()).then().statusCode(404);
    }

    @Test
    void everyProblemDocumentCarriesACorrelationId() {
        as(aliceToken).header("X-Correlation-Id", "trace-abc").get("/api/v1/customers/me").then().statusCode(404)
                .body("correlationId", equalTo("trace-abc")).header("X-Correlation-Id", notNullValue());
    }
}
