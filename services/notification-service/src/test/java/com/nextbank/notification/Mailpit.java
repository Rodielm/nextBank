package com.nextbank.notification;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A real Mailpit (same image as compose.yaml) so the tests read actual delivered mail through its HTTP API. */
final class Mailpit {

    static final GenericContainer<?> CONTAINER = new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.27"))
            .withExposedPorts(1025, 8025).waitingFor(Wait.forHttp("/livez").forPort(8025))
            .withStartupTimeout(Duration.ofSeconds(60));

    static {
        CONTAINER.start();
    }

    record Mail(String id, String messageId, String to, String subject) {}

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Mailpit() {}

    static String smtpHost() {
        return CONTAINER.getHost();
    }

    static int smtpPort() {
        return CONTAINER.getMappedPort(1025);
    }

    private static String api(String path) {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(8025) + "/api/v1" + path;
    }

    static List<Mail> messages() {
        try {
            JsonNode root = JSON.readTree(HTTP.send(HttpRequest.newBuilder(URI.create(api("/messages?limit=500"))).build(),
                    HttpResponse.BodyHandlers.ofString()).body());
            List<Mail> out = new ArrayList<>();
            for (JsonNode m : root.path("messages")) {
                out.add(new Mail(m.path("ID").asString(), m.path("MessageID").asString(),
                        m.path("To").path(0).path("Address").asString(), m.path("Subject").asString()));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Mailpit API unavailable", e);
        }
    }

    static List<Mail> sentTo(String address) {
        return messages().stream().filter(m -> m.to().equalsIgnoreCase(address)).toList();
    }
}
