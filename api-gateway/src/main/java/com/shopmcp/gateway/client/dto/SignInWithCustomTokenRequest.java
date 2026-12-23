package com.shopmcp.gateway.client.dto;

public record SignInWithCustomTokenRequest(String token, boolean returnSecureToken) {

    @Override
    public String toString() {
        return "SignInWithCustomTokenRequest[returnSecureToken=" + returnSecureToken + "]";
    }
}
