package com.nextbank.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.nextbank.transfer.adapter.out.ledger.ServiceTokenProvider;
import com.nextbank.transfer.application.LedgerOutcome;
import com.nextbank.transfer.application.port.LedgerClient;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The PRODUCTION client-credentials wiring against a real Keycloak: this service must be able to obtain, cache,
 * refresh and present its own token. Nothing is stubbed here, including the token provider.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "nextbank.transfer.processor.enabled=false")
class KeycloakClientCredentialsIntegrationTest {

    @DynamicPropertySource
    static void identityProvider(DynamicPropertyRegistry registry) {
        registry.add("NEXTBANK_ISSUER_URI", KeycloakContainer::issuer); // feeds issuer-uri AND the token endpoint
        registry.add("spring.security.oauth2.client.registration.ledger.client-secret", () -> KeycloakContainer.TRANSFER_SECRET);
        registry.add("nextbank.ledger.base-url", LedgerStub.SERVER::baseUrl);
    }

    @Autowired @Qualifier("ledgerTokenProvider") ServiceTokenProvider tokens;
    @Autowired LedgerClient ledger;
    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void reset() {
        LedgerStub.reset();
        tokens.invalidate();
    }

    private JsonNode claims(String token) throws Exception {
        return json.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
    }

    @Test
    void obtainsATokenForItsOwnIdentityScopedToTheLedgerOnly() throws Exception {
        JsonNode claims = claims(tokens.token());

        assertThat(claims.path("azp").asString()).isEqualTo("transfer-service");
        assertThat(claims.path("iss").asString()).isEqualTo(KeycloakContainer.issuer());
        assertThat(claims.path("aud").asString()).isEqualTo("account-service"); // not transfer-service: least privilege
        assertThat(claims.path("realm_access").path("roles").toString()).contains("ledger-client").doesNotContain("admin", "customer");
    }

    @Test
    void cachesTheTokenAndFetchesAFreshOneOnlyAfterItIsInvalidated() {
        String first = tokens.token();
        assertThat(tokens.token()).as("served from the cache, no round trip").isEqualTo(first);

        tokens.invalidate();

        assertThat(tokens.token()).as("after a 401 the next call must fetch a new token").isNotEqualTo(first);
    }

    @Test
    void theRealLedgerClientPresentsThatTokenAndTheUserItActsFor() throws Exception {
        LedgerStub.executes(UUID.randomUUID());
        UUID initiator = UUID.randomUUID();
        Transfer transfer = Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), initiator, UUID.randomUUID(),
                UUID.randomUUID(), Money.eur("5.00"), Instant.now());

        LedgerOutcome outcome = ledger.execute(transfer);

        assertThat(outcome).isInstanceOf(LedgerOutcome.Executed.class);
        LoggedRequest request = LedgerStub.SERVER.findAll(postRequestedFor(urlEqualTo(LedgerStub.PATH))).getFirst();
        String bearer = request.getHeader("Authorization");
        assertThat(bearer).startsWith("Bearer ");
        assertThat(claims(bearer.substring("Bearer ".length())).path("azp").asString()).isEqualTo("transfer-service");
        assertThat(request.getBodyAsString()).contains(initiator.toString());
    }
}
