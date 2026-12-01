package com.nextbank.transfer.adapter.in.web;

import com.nextbank.transfer.application.security.Caller;
import com.nextbank.transfer.application.security.ForbiddenException;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/** Builds the framework-free {@link Caller} from a token that Spring Security has ALREADY validated. */
final class JwtCallers {

    private JwtCallers() {}

    static Caller from(Jwt jwt) {
        try {
            return new Caller(UUID.fromString(jwt.getSubject()), JwtRoles.of(jwt));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ForbiddenException("The token subject is not a valid identifier");
        }
    }
}
