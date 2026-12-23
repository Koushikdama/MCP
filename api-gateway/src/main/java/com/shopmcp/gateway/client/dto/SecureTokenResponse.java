package com.shopmcp.gateway.client.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record SecureTokenResponse(@JsonProperty("id_token") String idToken,
                                  @JsonProperty("refresh_token") String refreshToken,
                                  @JsonProperty("expires_in") String expiresIn,
                                  @JsonProperty("user_id") String userId) {

    @Override
    public String toString() {
        return "SecureTokenResponse[userId=" + userId + "]";
    }
}
