package com.shopmcp.user.client.dto;

public record SignInWithPasswordResponse(String localId, String email, String idToken, String refreshToken,
                                         String expiresIn) {
}
