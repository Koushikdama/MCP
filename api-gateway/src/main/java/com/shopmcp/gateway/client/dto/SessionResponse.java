package com.shopmcp.gateway.client.dto;

import com.shopmcp.gateway.dto.response.AuthUserResponse;

public record SessionResponse(AuthUserResponse user, boolean claimsChanged) {
}
