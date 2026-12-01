package com.nextbank.customer;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/**
 * A REAL Keycloak (same image as compose.yaml) that imports the SAME realm template the project ships. The secrets
 * are random per run, so nothing sensitive is stored in the repository.
 */
final class KeycloakContainer {

    static final String DEMO_PASSWORD = "pw-" + UUID.randomUUID();
    static final String TRANSFER_SECRET = "secret-" + UUID.randomUUID();
    static final String RISK_SECRET = "risk-secret-" + UUID.randomUUID();

    static final GenericContainer<?> CONTAINER = new GenericContainer<>(DockerImageName.parse("quay.io/keycloak/keycloak:26.8.2"))
            .withCommand("start-dev", "--import-realm")
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin-" + UUID.randomUUID())
            .withEnv("NEXTBANK_DEMO_PASSWORD", DEMO_PASSWORD)
            .withEnv("TRANSFER_CLIENT_SECRET", TRANSFER_SECRET)
            .withEnv("RISK_CLIENT_SECRET", RISK_SECRET)
            .withFileSystemBind(Path.of("../../infrastructure/keycloak/realm").toAbsolutePath().normalize().toString(),
                    "/opt/keycloak/data/import", BindMode.READ_ONLY)
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/realms/nextbank/.well-known/openid-configuration").forPort(8080)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    static {
        CONTAINER.start();
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private KeycloakContainer() {}

    /** Tokens are requested through this URL, so Keycloak stamps exactly this issuer into them. */
    static String issuer() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(8080) + "/realms/nextbank";
    }

    private static String form(String... pairs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            sb.append(i == 0 ? "" : "&").append(URLEncoder.encode(pairs[i], StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(pairs[i + 1], StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private static String token(String body) {
        try {
            HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(issuer() + "/protocol/openid-connect/token"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            return JSON.readTree(response.body()).path("access_token").asString();
        } catch (Exception e) {
            throw new IllegalStateException("could not get a token from Keycloak", e);
        }
    }

    /** A real end-user token (alice, bob or ops) via the dev-only password client. */
    static String user(String username) {
        return token(form("grant_type", "password", "client_id", "nextbank-demo-cli", "username", username,
                "password", DEMO_PASSWORD));
    }

    /** The transfer-service service-account token (client credentials). */
    static String service() {
        return token(form("grant_type", "client_credentials", "client_id", "transfer-service",
                "client_secret", TRANSFER_SECRET));
    }

    /** The risk-client service-account token (client credentials): audience risk-service only. */
    static String riskService() {
        return token(form("grant_type", "client_credentials", "client_id", "transfer-risk-client",
                "client_secret", RISK_SECRET));
    }

    /** The {@code sub} claim of a token (decoded without verification: test inspection only). */
    static UUID subjectOf(String token) {
        try {
            byte[] payload = java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]);
            return UUID.fromString(JSON.readTree(payload).path("sub").asString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
