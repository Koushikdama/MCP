package com.shopmcp.gateway.client.dto;

public record FirebaseSession(String uid, String idToken, String refreshToken, long expiresInSeconds) {

    @Override
    public String toString() {
        return "FirebaseSession[uid=" + uid + ", expiresInSeconds=" + expiresInSeconds + "]";
    }
}
