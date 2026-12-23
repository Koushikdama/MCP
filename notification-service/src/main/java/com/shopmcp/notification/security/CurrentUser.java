package com.shopmcp.notification.security;

import java.util.Set;
import org.springframework.security.core.AuthenticatedPrincipal;

public record CurrentUser(String userId, String email, String name, Set<String> roles, Set<String> permissions)
        implements AuthenticatedPrincipal {

    public CurrentUser {
        roles = Set.copyOf(roles);
        permissions = Set.copyOf(permissions);
    }

    @Override
    public String getName() {
        return userId;
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasRole(SystemRole role) {
        return roles.contains(role.name());
    }

    public boolean isAdmin() {
        return hasRole(SystemRole.ADMIN);
    }

    public boolean isVendor() {
        return hasRole(SystemRole.VENDOR);
    }

    public boolean hasPermission(Permission permission) {
        return permissions.contains(permission.value());
    }
}
