package com.shopmcp.user.dto.response;

public record FederatedSessionResponse(String customToken, AuthUserResponse user, boolean created) {

    @Override
    public String toString() {
        return "FederatedSessionResponse[userId=" + user.id() + ", created=" + created + "]";
    }
}
