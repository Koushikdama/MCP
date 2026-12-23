package com.shopmcp.gateway.dto.response;

import java.util.List;

public record AuthUserResponse(String id, String email, String firstName, String lastName, List<String> roles,
                               List<String> permissions) {

    public AuthUserResponse {
        roles = roles == null ? List.of() : List.copyOf(roles);
        permissions = permissions == null ? List.of() : List.copyOf(permissions);
    }
}
