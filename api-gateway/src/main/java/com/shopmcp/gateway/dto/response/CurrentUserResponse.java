package com.shopmcp.gateway.dto.response;

import java.util.List;

public record CurrentUserResponse(String userId, String email, String name, boolean emailVerified,
                                  List<String> roles, List<String> permissions) {

    public CurrentUserResponse {
        roles = roles == null ? List.of() : List.copyOf(roles);
        permissions = permissions == null ? List.of() : List.copyOf(permissions);
    }
}
