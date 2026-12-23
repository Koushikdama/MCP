package com.shopmcp.gateway.oauth2;

public record AuthorizationParameters(String responseType, String clientId, String redirectUri,
                                      String codeChallenge, String codeChallengeMethod, String state) {
}
