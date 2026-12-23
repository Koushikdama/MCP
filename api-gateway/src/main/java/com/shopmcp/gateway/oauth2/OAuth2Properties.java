package com.shopmcp.gateway.oauth2;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.gateway.oauth2")
public record OAuth2Properties(String issuer, Duration authorizationRequestTtl, Duration authorizationCodeTtl,
                               Duration authorizationRestartTtl, List<RegisteredClient> clients) {

    public OAuth2Properties {
        clients = clients == null ? List.of() : List.copyOf(clients);
        authorizationRestartTtl = authorizationRestartTtl == null ? authorizationRequestTtl
                : authorizationRestartTtl;
    }

    public record RegisteredClient(String clientId, String name, List<String> redirectUris, SignInMethod signIn) {

        public RegisteredClient {
            redirectUris = redirectUris == null ? List.of() : List.copyOf(redirectUris);
            signIn = signIn == null ? SignInMethod.PAGE : signIn;
        }
    }
}
