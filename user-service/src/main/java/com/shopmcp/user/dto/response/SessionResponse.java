package com.shopmcp.user.dto.response;

public record SessionResponse(AuthUserResponse user, boolean claimsChanged) {
}
