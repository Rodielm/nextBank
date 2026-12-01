package com.nextbank.notification;

import java.net.URI;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sqs.SqsClient;

/** One local AWS emulator (same image and tag as compose.yaml) shared by the tests that need a real broker. */
final class Floci {

    static final GenericContainer<?> CONTAINER = new GenericContainer<>(DockerImageName.parse("floci/floci:2.5.0"))
            .withExposedPorts(4566).waitingFor(Wait.forHealthcheck()).withStartupTimeout(Duration.ofSeconds(90));

    static {
        CONTAINER.start();
    }

    private Floci() {}

    static String endpoint() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(4566);
    }

    private static final StaticCredentialsProvider CREDENTIALS =
            StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));

    static SnsClient sns() {
        return SnsClient.builder().endpointOverride(URI.create(endpoint())).region(Region.EU_WEST_1)
                .credentialsProvider(CREDENTIALS).build();
    }

    static SqsClient sqs() {
        return SqsClient.builder().endpointOverride(URI.create(endpoint())).region(Region.EU_WEST_1)
                .credentialsProvider(CREDENTIALS).build();
    }
}
