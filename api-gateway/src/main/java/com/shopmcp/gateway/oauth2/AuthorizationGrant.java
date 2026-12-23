package com.shopmcp.gateway.oauth2;

import com.shopmcp.gateway.dto.response.TokenResponse;

public record AuthorizationGrant(String clientId, String redirectUri, String codeChallenge, TokenResponse tokens) {

    @Override
    public String toString() {
        return "AuthorizationGrant[clientId=" + clientId + "]";
    }
}
