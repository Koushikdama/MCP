package com.shopmcp.gateway.oauth2;

public record GoogleLogin(String requestId, String codeVerifier, String nonce) {

    @Override
    public String toString() {
        return "GoogleLogin[]";
    }
}
