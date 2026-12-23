package com.shopmcp.gateway.oauth2;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class RegisteredClients {

    private final Map<String, OAuth2Properties.RegisteredClient> byId;

    public RegisteredClients(OAuth2Properties properties) {
        validate(properties.clients());
        this.byId = properties.clients().stream()
                .collect(Collectors.toUnmodifiableMap(OAuth2Properties.RegisteredClient::clientId,
                        Function.identity()));
    }

    public Optional<OAuth2Properties.RegisteredClient> find(String clientId) {
        return clientId == null ? Optional.empty() : Optional.ofNullable(byId.get(clientId));
    }

    private static void validate(List<OAuth2Properties.RegisteredClient> clients) {
        Set<String> seen = new HashSet<>();
        for (OAuth2Properties.RegisteredClient client : clients) {
            if (client.clientId() == null || client.clientId().isBlank() || !seen.add(client.clientId())) {
                throw new IllegalStateException("OAuth2 client ids must be present and unique: " + client.clientId());
            }
            if (client.redirectUris().isEmpty()) {
                throw new IllegalStateException("OAuth2 client " + client.clientId() + " has no redirect URIs");
            }
        }
    }
}
