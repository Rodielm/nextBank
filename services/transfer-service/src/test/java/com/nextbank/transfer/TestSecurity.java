package com.nextbank.transfer;

import com.nextbank.transfer.adapter.out.ledger.ServiceTokenProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;

/**
 * Test doubles for the two places security touches the network: the issuer check (the key is local) and this
 * service's own client-credentials token (a fixed string, so no test ever contacts an identity provider).
 */
@TestConfiguration(proxyBeanMethods = false)
class TestSecurity {

    static final String SERVICE_TOKEN = "test-service-token";

    @Bean
    OAuth2TokenValidator<Jwt> issuerValidator() {
        return new JwtIssuerValidator(TestJwt.ISSUER);
    }

    @Bean
    @Primary
    ServiceTokenProvider stubServiceTokens() {
        return new ServiceTokenProvider() {
            @Override
            public String token() {
                return SERVICE_TOKEN;
            }

            @Override
            public void invalidate() {
                // nothing cached
            }
        };
    }
}
