package com.nextbank.customer.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ClockConfig {

    /** Single UTC time source; injected everywhere so tests can fix time. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
