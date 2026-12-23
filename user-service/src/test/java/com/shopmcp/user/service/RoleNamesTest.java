package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoleNamesTest {

    @Test
    void systemRolesFirstThenCustomAlphabetically() {
        assertThat(RoleNames.ordered(List.of("SUPPORT_AGENT", "ADMIN", "USER", "AUDITOR", "VENDOR")))
                .containsExactly("USER", "VENDOR", "ADMIN", "AUDITOR", "SUPPORT_AGENT");
        assertThat(RoleNames.with(List.of("USER"), "ADMIN")).containsExactly("USER", "ADMIN");
        assertThat(RoleNames.without(List.of("USER", "VENDOR"), "VENDOR")).containsExactly("USER");
    }

    @Test
    void claimsLeaveAdminPermissionsToTheGateway() {
        RolePermissions permissions = new RolePermissions(Map.of("SUPPORT_AGENT", Set.of("users:read", "orders:read"),
                "AUDITOR", Set.of("orders:read", "payments:read")));

        assertThat(permissions.claims(List.of("USER", "SUPPORT_AGENT", "AUDITOR")))
                .containsExactly("orders:read", "payments:read", "users:read");
        assertThat(permissions.claims(List.of("USER", "ADMIN", "SUPPORT_AGENT"))).isEmpty();
        assertThat(permissions.effective(List.of("USER", "ADMIN"))).hasSize(11);
        assertThat(permissions.effective(List.of("USER", "VENDOR"))).isEmpty();
    }
}
