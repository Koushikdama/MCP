package com.shopmcp.user.dto.response;

import java.util.List;

public record AuthUserResponse(String id, String email, String firstName, String lastName, List<String> roles,
                               List<String> permissions) {
}
