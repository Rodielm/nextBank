package com.nextbank.transfer;

import com.nextbank.transfer.application.TransferInitiationService;
import com.nextbank.transfer.application.TransferProcessor;
import com.nextbank.transfer.application.port.TransferRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Shared setup: real PostgreSQL (Testcontainers), fake ledger (WireMock), and the background scheduler OFF so
 * each test drives the processor deterministically. All subclasses share one cached Spring context.
 */
@Import({TestcontainersConfiguration.class, TestSecurity.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // validate tokens with a LOCAL key (no identity provider); issuer, expiry and audience are still checked
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=",
        "nextbank.transfer.processor.enabled=false",
        "nextbank.transfer.processor.lease=2s",
        "nextbank.transfer.retry.base=10ms",
        "nextbank.transfer.retry.cap=50ms",
        "nextbank.ledger.read-timeout=1s",
        // the breaker has its own tests; here it must never open and distort unrelated scenarios
        "nextbank.ledger.circuit-breaker.window-size=1000",
        "nextbank.ledger.circuit-breaker.minimum-calls=1000",
        "nextbank.risk.read-timeout=1s",
        "nextbank.risk.circuit-breaker.window-size=1000",
        "nextbank.risk.circuit-breaker.minimum-calls=1000"})
abstract class AbstractIntegrationTest {

    @DynamicPropertySource
    static void ledgerUrl(DynamicPropertyRegistry registry) {
        registry.add("nextbank.ledger.base-url", LedgerStub.SERVER::baseUrl);
        registry.add("nextbank.risk.base-url", RiskStub.SERVER::baseUrl);
        TestJwt.register(registry);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransferRepository repository;
    @Autowired TransferInitiationService initiation;
    @Autowired TransferProcessor processor;

    @BeforeEach
    void cleanSlate() {
        jdbc.execute("truncate table transfer");
        jdbc.execute("truncate table outbox_event");
        LedgerStub.reset();
        RiskStub.SERVER.resetAll();
    }
}
