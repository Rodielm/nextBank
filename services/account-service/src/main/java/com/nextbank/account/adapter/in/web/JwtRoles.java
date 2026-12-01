package com.nextbank.account.adapter.in.web;

import com.nextbank.account.application.security.Role;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The ONE place that turns token claims into roles. Keycloak puts realm roles under {@code realm_access.roles}.
 * Unknown role names are ignored, so a role added in the identity provider grants nothing here until it is
 * deliberately mapped (least privilege).
 */
final class JwtRoles {

    private JwtRoles() {}

    static Set<Role> of(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        Set<Role> roles = EnumSet.noneOf(Role.class);
        if (realmAccess != null && realmAccess.get("roles") instanceof List<?> names) {
            for (Object name : names) {
                if (name instanceof String s) {
                    switch (s) {
                        case "customer" -> roles.add(Role.CUSTOMER);
                        case "admin" -> roles.add(Role.ADMIN);
                        case "ledger-client" -> roles.add(Role.LEDGER_CLIENT);
                        default -> { /* not a role of this service */ }
                    }
                }
            }
        }
        return roles;
    }
}
