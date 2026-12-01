package com.nextbank.transfer;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Nobody calls the processor here: the background scheduler alone must drive the transfer to completion. */
@Import({TestcontainersConfiguration.class, TestSecurity.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=",
        "nextbank.transfer.processor.enabled=true",
        "nextbank.transfer.processor.poll-interval=50ms",
        "nextbank.transfer.retry.base=10ms",
        "nextbank.transfer.retry.cap=50ms",
        "nextbank.ledger.circuit-breaker.window-size=1000",
        "nextbank.ledger.circuit-breaker.minimum-calls=1000"})
class SchedulerEndToEndTest {

    @DynamicPropertySource
    static void ledgerUrl(DynamicPropertyRegistry registry) {
        registry.add("nextbank.ledger.base-url", LedgerStub.SERVER::baseUrl);
        TestJwt.register(registry);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        LedgerStub.reset();
    }

    static final String TOKEN = TestJwt.customer(UUID.randomUUID());

    private String createTransfer() {
        return given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + TOKEN)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("fromAccountId", UUID.randomUUID().toString(), "toAccountId", UUID.randomUUID().toString(),
                        "amount", Map.of("amount", "12.00", "currency", "EUR")))
                .post("/api/v1/transfers").then().statusCode(202).extract().path("id");
    }

    private String statusOf(String id) {
        return given().port(port).header("Authorization", "Bearer " + TOKEN).get("/api/v1/transfers/{id}", id).then().extract().path("status");
    }

    @Test
    void theBackgroundWorkerCompletesAnAcceptedTransferOnItsOwn() {
        UUID ledgerTx = UUID.randomUUID();
        LedgerStub.executes(ledgerTx);
        String id = createTransfer();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(id)).isEqualTo("COMPLETED"));
        given().port(port).header("Authorization", "Bearer " + TOKEN).get("/api/v1/transfers/{id}", id).then().body("ledgerTransactionId", equalTo(ledgerTx.toString()));
    }

    @Test
    void itKeepsRetryingThroughAnOutageAndFinishesOnceTheLedgerIsBack() {
        LedgerStub.failsWith(503);
        String id = createTransfer();
        await().atMost(Duration.ofSeconds(10)).until(() ->
                jdbc.queryForObject("select attempts from transfer where id = ?::uuid", Integer.class, id) >= 3);
        assertThat(statusOf(id)).as("an outage must never fail a transfer").isEqualTo("PENDING");

        LedgerStub.executes(UUID.randomUUID());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(statusOf(id)).isEqualTo("COMPLETED"));
    }
}
