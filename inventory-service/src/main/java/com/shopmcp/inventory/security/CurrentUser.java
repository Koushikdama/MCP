package com.shopmcp.inventory.security;

import java.util.Set;

public record CurrentUser(String userId, String email, String name, Set<String> roles, Set<String> permissions) {

    public CurrentUser {
        roles = Set.copyOf(roles);
        permissions = Set.copyOf(permissions);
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
