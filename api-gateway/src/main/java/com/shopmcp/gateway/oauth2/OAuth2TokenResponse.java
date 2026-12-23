package com.shopmcp.gateway.oauth2;

import com.fasterxml.jackson.annotation.JsonProperty;

public record OAuth2TokenResponse(@JsonProperty("access_token") String accessToken,
                                  @JsonProperty("token_type") String tokenType,
                                  @JsonProperty("expires_in") long expiresIn,
                                  @JsonProperty("refresh_token") String refreshToken) {

    @Override
    public String toString() {
        return "OAuth2TokenResponse[tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}
