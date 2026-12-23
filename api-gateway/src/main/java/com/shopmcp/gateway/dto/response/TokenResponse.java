package com.shopmcp.gateway.dto.response;

public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn,
                            AuthUserResponse user) {

    public static final String BEARER = "Bearer";

    @Override
    public String toString() {
        return "TokenResponse[tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}
