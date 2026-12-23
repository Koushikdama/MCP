package com.shopmcp.gateway.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.security.oauth2.jwt.Jwt;

class AccessPolicyTest {

    private static final AccessProperties.PermissionDefinition ORDERS_READ =
            new AccessProperties.PermissionDefinition("orders:read", "View all orders", PermissionScope.DELEGABLE);
    private static final AccessProperties.PermissionDefinition ORDERS_READ_OWN =
            new AccessProperties.PermissionDefinition("orders:read:own", "View own orders", PermissionScope.OWN);
    private static final AccessProperties.PermissionDefinition ROLES_MANAGE =
            new AccessProperties.PermissionDefinition("roles:manage", "Manage roles", PermissionScope.SYSTEM);
    private static final AccessProperties.RoleDefinition USER =
            new AccessProperties.RoleDefinition("USER", "Customer", "Everyone", List.of("orders:read:own"));
    private static final AccessProperties.AccessRule ORDERS = new AccessProperties.AccessRule("orders-read",
            List.of("GET"), List.of("/api/orders", "/api/orders/*"), null, List.of("orders:read", "orders:read:own"));
    private static final AccessProperties.AccessRule CATCH_ALL = new AccessProperties.AccessRule("public",
            List.of(), List.of("/api/**"), AccessLevel.PUBLIC, List.of());

    @Test
    void firstMatchingRuleWins() {
        AccessPolicy policy = policy(List.of(ORDERS, CATCH_ALL));

        assertThat(policy.match(HttpMethod.GET, PathContainer.parsePath("/api/orders/o-1")))
                .hasValueSatisfying(rule -> assertThat(rule.id()).isEqualTo("orders-read"));
        assertThat(policy.match(HttpMethod.POST, PathContainer.parsePath("/api/orders/o-1")))
                .hasValueSatisfying(rule -> assertThat(rule.id()).isEqualTo("public"));
        assertThat(policy.match(HttpMethod.GET, PathContainer.parsePath("/other"))).isEmpty();
    }

    @Test
    void effectivePermissionsCombineRolesWithDelegableClaimsOnly() {
        AccessPolicy policy = policy(List.of(ORDERS));
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").subject("user-1")
                .claim("roles", List.of("USER", "SUPPORT_AGENT"))
                .claim("permissions", List.of("orders:read", "roles:manage", "unknown:thing"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();

        assertThat(policy.effectivePermissions(jwt)).containsExactlyInAnyOrder("orders:read:own", "orders:read");
    }

    @Test
    void rejectsRulesThatNameUnknownPermissions() {
        AccessProperties.AccessRule broken = new AccessProperties.AccessRule("broken", List.of(),
                List.of("/api/x"), AccessLevel.PERMISSION, List.of("x:unknown"));

        assertThatThrownBy(() -> policy(List.of(broken)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rule broken has unknown permission x:unknown");
    }

    @Test
    void rejectsPermissionRulesWithoutPermissions() {
        AccessProperties.AccessRule broken = new AccessProperties.AccessRule("empty", List.of(),
                List.of("/api/x"), null, List.of());

        assertThatThrownBy(() -> policy(List.of(broken)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rule empty needs any-of permissions");
    }

    private static AccessPolicy policy(List<AccessProperties.AccessRule> rules) {
        return new AccessPolicy(new AccessProperties(List.of(ORDERS_READ, ORDERS_READ_OWN, ROLES_MANAGE),
                List.of(USER), rules));
    }
}
