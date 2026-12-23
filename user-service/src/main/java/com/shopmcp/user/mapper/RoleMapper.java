package com.shopmcp.user.mapper;

import com.shopmcp.user.dto.response.PermissionResponse;
import com.shopmcp.user.dto.response.RoleResponse;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.security.Permission;
import java.util.List;

public final class RoleMapper {

    private static final char SEPARATOR = ':';

    private RoleMapper() {
    }

    public static RoleResponse toResponse(Role role, long userCount) {
        List<String> permissions = role.isAdmin() ? allPermissions() : role.permissions().stream().sorted().toList();
        return new RoleResponse(role.id(), role.name(), role.type(), role.description(), permissions, role.isAdmin(),
                userCount, role.system() ? null : role.createdBy(), role.createdAt(), role.updatedAt());
    }

    public static PermissionResponse toPermissionResponse(Permission permission) {
        String value = permission.value();
        int separator = value.indexOf(SEPARATOR);
        return new PermissionResponse(value, value.substring(0, separator), value.substring(separator + 1),
                permission.description());
    }

    public static List<String> allPermissions() {
        return Permission.allValues().stream().sorted().toList();
    }
}
