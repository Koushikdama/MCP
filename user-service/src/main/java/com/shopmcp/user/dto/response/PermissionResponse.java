package com.shopmcp.user.dto.response;

public record PermissionResponse(String permission, String resource, String action, String description) {
}
