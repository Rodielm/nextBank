package com.nextbank.transfer.config;

import com.nextbank.transfer.adapter.out.ledger.RestLedgerClient;
import com.nextbank.transfer.application.RetryPolicy;
import com.nextbank.transfer.application.TransferInitiationService;
import com.nextbank.transfer.application.TransferProcessor;
import com.nextbank.transfer.application.TransferQueryService;
import com.nextbank.transfer.application.port.EventPublisher;
import com.nextbank.transfer.application.port.LedgerClient;
import com.nextbank.transfer.application.port.TransactionRunner;
import com.nextbank.transfer.application.port.TransferRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Wires the framework-free application layer. Every tunable is an explicit, documented property. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ApplicationConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    TransferInitiationService transferInitiationService(TransferRepository repository, Clock clock) {
        return new TransferInitiationService(repository, clock);
    }

    @Bean
    TransferQueryService transferQueryService(TransferRepository repository) {
        return new TransferQueryService(repository);
    }

    @Bean
    RetryPolicy retryPolicy(@Value("${nextbank.transfer.retry.base:1s}") Duration base,
            @Value("${nextbank.transfer.retry.cap:5m}") Duration cap) {
        return new RetryPolicy(base, cap, ThreadLocalRandom.current());
    }

    @Bean
    TransferProcessor transferProcessor(TransferRepository repository, LedgerClient ledger,
            TransactionRunner transactions, EventPublisher events, RetryPolicy retryPolicy, Clock clock, @Value("${nextbank.transfer.processor.batch-size:20}") int batchSize,
            @Value("${nextbank.transfer.processor.lease:30s}") Duration lease) {
        return new TransferProcessor(repository, ledger, transactions, events, retryPolicy, clock, batchSize, lease);
    }

    @Bean
    CircuitBreaker ledgerCircuitBreaker(
            @Value("${nextbank.ledger.circuit-breaker.window-size:10}") int windowSize,
            @Value("${nextbank.ledger.circuit-breaker.minimum-calls:5}") int minimumCalls,
            @Value("${nextbank.ledger.circuit-breaker.failure-rate-threshold:50}") float failureRate,
            @Value("${nextbank.ledger.circuit-breaker.open-duration:10s}") Duration openDuration,
            @Value("${nextbank.ledger.circuit-breaker.half-open-calls:3}") int halfOpenCalls) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(windowSize).minimumNumberOfCalls(minimumCalls)
                .failureRateThreshold(failureRate).waitDurationInOpenState(openDuration)
                .permittedNumberOfCallsInHalfOpenState(halfOpenCalls)
                // only "no definitive answer" counts as a failure; business refusals are healthy responses
                .recordExceptions(com.nextbank.transfer.application.LedgerUnavailableException.class)
                .build();
        return CircuitBreaker.of("ledger", config);
    }

    @Bean
    LedgerClient ledgerClient(@Value("${nextbank.ledger.base-url}") String baseUrl,
            @Value("${nextbank.ledger.connect-timeout:1s}") Duration connectTimeout,
            @Value("${nextbank.ledger.read-timeout:3s}") Duration readTimeout, CircuitBreaker breaker,
            JsonMapper json) {
        // HTTP/1.1 explicitly: the JDK client otherwise tries an h2c upgrade, which breaks POSTs with a body
        // against servers that do not enable cleartext HTTP/2.
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build());
        factory.setReadTimeout(readTimeout); // without a timeout, one stuck call would hold a worker forever
        return new RestLedgerClient(RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build(), breaker,
                json);
    }
}
