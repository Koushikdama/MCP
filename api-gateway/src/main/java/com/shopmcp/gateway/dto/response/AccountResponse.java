package com.shopmcp.gateway.dto.response;

import java.time.Instant;
import java.util.List;

public record AccountResponse(String id, String email, String firstName, String lastName, String phone,
                              String status, List<String> roles, List<String> permissions, Instant lastLoginAt,
                              Instant createdAt, Instant updatedAt) {

    public AccountResponse {
        roles = roles == null ? List.of() : List.copyOf(roles);
        permissions = permissions == null ? List.of() : List.copyOf(permissions);
    }
}
