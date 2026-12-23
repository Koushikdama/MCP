package com.shopmcp.gateway.controller;

import com.shopmcp.gateway.oauth2.AuthorizationServerMetadata;
import com.shopmcp.gateway.oauth2.AuthorizationService;
import com.shopmcp.gateway.oauth2.OAuth2Properties;
import com.shopmcp.gateway.oauth2.Pkce;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@Tag(name = "oauth2", description = "Authorization code flow with PKCE (S256) for ShopMCP apps")
public class OAuth2MetadataController {

    public static final String METADATA_PATH = "/.well-known/oauth-authorization-server";
    private static final String NO_CLIENT_AUTHENTICATION = "none";

    private final AuthorizationServerMetadata metadata;

    public OAuth2MetadataController(OAuth2Properties properties) {
        String issuer = properties.issuer();
        this.metadata = new AuthorizationServerMetadata(issuer, issuer + "/oauth2/authorize",
                issuer + "/oauth2/token", List.of(AuthorizationService.RESPONSE_TYPE_CODE),
                List.of(AuthorizationService.GRANT_AUTHORIZATION_CODE, AuthorizationService.GRANT_REFRESH_TOKEN),
                List.of(Pkce.S256), List.of(NO_CLIENT_AUTHENTICATION));
    }

    @GetMapping(METADATA_PATH)
    @Operation(summary = "Authorization server metadata", description = "RFC 8414 discovery document.")
    public Mono<AuthorizationServerMetadata> metadata() {
        return Mono.just(metadata);
    }
}
