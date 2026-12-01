package com.nextbank.risk;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Mints signed access tokens shaped like Keycloak's, so the REAL resource-server validation (signature, issuer,
 * expiry, audience) is exercised without a running identity provider. The key pair is generated on every run:
 * no private key is stored in the repository.
 */
public final class TestJwt {

    public static final String ISSUER = "http://127.0.0.1:8180/realms/nextbank";
    public static final String AUDIENCE = "risk-service";

    private static final KeyPair KEYS = generate();
    private static final KeyPair OTHER_KEYS = generate();
    private static final Path PUBLIC_KEY_FILE = writePublicKey();

    private TestJwt() {}

    /** Points the resource server at the test public key instead of the issuer's JWKS endpoint. */
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location", () -> "file:" + PUBLIC_KEY_FILE);
    }

    /** A genuine risk-client service token, as the Transfer Service presents. */
    public static String service() {
        return token().subject(UUID.randomUUID()).roles("risk-client").sign();
    }

    public static String customer(UUID subject) {
        return token().subject(subject).roles("customer").sign();
    }

    public static String admin() {
        return token().subject(UUID.randomUUID()).roles("admin").sign();
    }

    public static String ledgerService() {
        return token().subject(UUID.randomUUID()).roles("ledger-client").sign();
    }

    public static Builder token() {
        return new Builder();
    }

    public static final class Builder {
        private String subject = UUID.randomUUID().toString();
        private List<String> roles = List.of();
        private List<String> audience = List.of(AUDIENCE);
        private String issuer = ISSUER;
        private Duration lifetime = Duration.ofMinutes(5);
        private Instant notBefore = null;
        private boolean wrongKey = false;

        public Builder subject(UUID s) { this.subject = s.toString(); return this; }
        /** A subject that is not a UUID, to prove the service refuses identities it cannot interpret. */
        public Builder rawSubject(String s) { this.subject = s; return this; }
        public Builder roles(String... r) { this.roles = List.of(r); return this; }
        public Builder audience(String... a) { this.audience = List.of(a); return this; }
        public Builder issuer(String i) { this.issuer = i; return this; }
        public Builder lifetime(Duration d) { this.lifetime = d; return this; }
        public Builder notBefore(Instant t) { this.notBefore = t; return this; }
        public Builder signedWithWrongKey() { this.wrongKey = true; return this; }

        private JWTClaimsSet claims() {
            Instant now = Instant.now();
            JWTClaimsSet.Builder c = new JWTClaimsSet.Builder().subject(subject).issuer(issuer)
                    .audience(audience).issueTime(Date.from(now)).expirationTime(Date.from(now.plus(lifetime)))
                    .jwtID(UUID.randomUUID().toString()).claim("realm_access", Map.of("roles", roles));
            if (notBefore != null) {
                c.notBeforeTime(Date.from(notBefore));
            }
            return c.build();
        }

        public String sign() {
            try {
                SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT)
                        .keyID("test").build(), claims());
                jwt.sign(new RSASSASigner((RSAPrivateKey) (wrongKey ? OTHER_KEYS : KEYS).getPrivate()));
                return jwt.serialize();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        /** An UNSIGNED token ("alg": "none"): a classic attack that a correct validator must refuse. */
        public String unsigned() {
            return new PlainJWT(claims()).serialize();
        }
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path writePublicKey() {
        try {
            Path file = Files.createTempFile("nextbank-test-public-", ".pem");
            file.toFile().deleteOnExit();
            String pem = "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n";
            Files.writeString(file, pem);
            return file;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
