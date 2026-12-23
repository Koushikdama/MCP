package com.shopmcp.gateway.client.dto;

import com.shopmcp.gateway.dto.response.AuthUserResponse;

public record FederatedSessionResponse(String customToken, AuthUserResponse user, boolean created) {

    @Override
    public String toString() {
        return "FederatedSessionResponse[userId=" + (user == null ? "" : user.id()) + ", created=" + created + "]";
    }
}
