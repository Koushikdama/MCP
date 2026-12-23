package com.shopmcp.vendor.client.dto;

public record RoleChangeRequestDto(String role, RoleAction action) {

    public static RoleChangeRequestDto grant(String role) {
        return new RoleChangeRequestDto(role, RoleAction.GRANT);
    }
}
