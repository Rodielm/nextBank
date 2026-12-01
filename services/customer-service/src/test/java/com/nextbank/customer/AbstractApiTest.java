package com.nextbank.customer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base for tests that call the real HTTP API. The resource server validates tokens with a LOCAL public key (the
 * issuer-uri is blanked so it does not try to reach Keycloak), and with the SAME validators as production:
 * expiry/not-before (Spring default), audience (from the application properties) and issuer (added below).
 */
@Import({TestcontainersConfiguration.class, AbstractApiTest.TestIssuerValidator.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.security.oauth2.resourceserver.jwt.issuer-uri=")
abstract class AbstractApiTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class TestIssuerValidator {
        @Bean
        OAuth2TokenValidator<Jwt> issuerValidator() {
            return new JwtIssuerValidator(TestJwt.ISSUER);
        }
    }

    @DynamicPropertySource
    static void jwtKey(DynamicPropertyRegistry registry) {
        TestJwt.register(registry);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
}
