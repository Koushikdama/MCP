package com.shopmcp.gateway.client.dto;

public record SignInWithPasswordRequest(String email, String password, boolean returnSecureToken) {

    @Override
    public String toString() {
        return "SignInWithPasswordRequest[returnSecureToken=" + returnSecureToken + "]";
    }
}
