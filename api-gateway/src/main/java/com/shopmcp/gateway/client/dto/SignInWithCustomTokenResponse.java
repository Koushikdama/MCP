package com.shopmcp.gateway.client.dto;

public record SignInWithCustomTokenResponse(String idToken, String refreshToken, String expiresIn) {

    @Override
    public String toString() {
        return "SignInWithCustomTokenResponse[expiresIn=" + expiresIn + "]";
    }
}
