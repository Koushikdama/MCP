package com.shopmcp.user.entity;

import com.shopmcp.user.security.SystemRole;
import java.time.Instant;
import java.util.List;

public record Role(String id, String name, String description, boolean system, List<String> permissions,
                   String createdBy, Instant createdAt, Instant updatedAt) {

    public Role {
        permissions = List.copyOf(permissions);
    }

    public static Role newCustom(String id, String name, String description, List<String> permissions,
                                 String createdBy, Instant now) {
        return new Role(id, name, description, false, permissions, createdBy, now, now);
    }

    public boolean isAdmin() {
        return SystemRole.ADMIN.name().equals(name);
    }

    public RoleType type() {
        return system ? RoleType.SYSTEM : RoleType.CUSTOM;
    }

    public Role withDefinition(String newDescription, List<String> newPermissions, Instant now) {
        return new Role(id, name, newDescription, system, newPermissions, createdBy, createdAt, now);
    }
}
