package com.nextbank.account.adapter.in.web;

import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * OAuth 2.0 resource server: every request must carry a bearer JWT whose signature, issuer, expiry and AUDIENCE
 * were validated by Spring Security (configured under spring.security.oauth2.resourceserver.jwt.*).
 *
 * <p>Coarse authorisation (which role may reach which URL) is declared here and fails CLOSED: anything not listed
 * is {@code denyAll}. Fine-grained authorisation (does THIS caller own THIS account) is enforced in the use cases,
 * because a URL rule cannot know who owns an object.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ProblemSecurityHandlers problems) throws Exception {
        http
                // Stateless bearer-token API: no cookies, no session, so there is no ambient credential to forge.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // service-to-service only: a user token, even an admin's, can never reach it
                        .requestMatchers("/internal/**").hasRole("LEDGER_CLIENT")
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        // creating money is privileged (also enforced again in the use case)
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts/*/fundings").hasRole("ADMIN")
                        .requestMatchers("/api/v1/**").hasAnyRole("CUSTOMER", "ADMIN")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(authenticationConverter()))
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .exceptionHandling(e -> e.authenticationEntryPoint(problems).accessDeniedHandler(problems));
        return http.build();
    }

    private static JwtAuthenticationConverter authenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> JwtRoles.of(jwt).stream()
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r.name())).collect(Collectors.toSet()));
        return converter;
    }
}
