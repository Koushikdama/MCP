package com.shopmcp.user.dto.response;

import com.shopmcp.user.entity.RoleType;
import java.time.Instant;
import java.util.List;

public record RoleResponse(String id, String name, RoleType type, String description, List<String> permissions,
                           boolean implicitPermissions, long userCount, String createdBy, Instant createdAt,
                           Instant updatedAt) {
}
