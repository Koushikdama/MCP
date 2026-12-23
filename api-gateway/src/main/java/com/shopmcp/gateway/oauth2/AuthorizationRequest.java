package com.shopmcp.gateway.oauth2;

public record AuthorizationRequest(String id, String clientId, String clientName, String redirectUri,
                                   String codeChallenge, String state, SignInMethod signIn) {

    public boolean googleOnly() {
        return signIn == SignInMethod.GOOGLE;
    }
}
