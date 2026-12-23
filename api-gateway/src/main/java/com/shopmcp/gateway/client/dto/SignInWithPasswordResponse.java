package com.shopmcp.gateway.client.dto;

public record SignInWithPasswordResponse(String localId, String email, String idToken, String refreshToken,
                                         String expiresIn) {

    @Override
    public String toString() {
        return "SignInWithPasswordResponse[localId=" + localId + "]";
    }
}
