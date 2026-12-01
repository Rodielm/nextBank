package com.nextbank.transfer.adapter.in.web;

import com.nextbank.transfer.application.security.Role;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The ONE place that turns token claims into roles (Keycloak: {@code realm_access.roles}). Unknown names are
 * ignored, so a role added in the identity provider grants nothing here until deliberately mapped. Note that the
 * service role {@code ledger-client} is NOT mapped: this API is for customers and admins only.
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
                        default -> { /* not a role of this service */ }
                    }
                }
            }
        }
        return roles;
    }
}
