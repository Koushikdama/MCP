package com.shopmcp.gateway.controller;

import com.shopmcp.gateway.oauth2.AuthorizationService;
import com.shopmcp.gateway.oauth2.OAuth2Error;
import com.shopmcp.gateway.oauth2.OAuth2ErrorResponse;
import com.shopmcp.gateway.oauth2.OAuth2Exception;
import com.shopmcp.gateway.oauth2.OAuth2TokenResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/oauth2")
@Tag(name = "oauth2", description = "Authorization code flow with PKCE (S256) for ShopMCP apps")
public class OAuth2TokenController {

    private static final String NO_CACHE = "no-cache";

    private final AuthorizationService authorizationService;

    public OAuth2TokenController(AuthorizationService authorizationService) {
        this.authorizationService = authorizationService;
    }

    @PostMapping(path = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Token endpoint", description = "grant_type=authorization_code with code, redirect_uri, "
            + "client_id and code_verifier, or grant_type=refresh_token with refresh_token and client_id. "
            + "Public clients only: no client secret.")
    public Mono<ResponseEntity<OAuth2TokenResponse>> token(ServerWebExchange exchange) {
        return exchange.getFormData().flatMap(this::grant).map(OAuth2TokenController::noStore);
    }

    @ExceptionHandler(OAuth2Exception.class)
    public ResponseEntity<OAuth2ErrorResponse> oauth2Error(OAuth2Exception error) {
        return ResponseEntity.status(error.status())
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, NO_CACHE)
                .body(new OAuth2ErrorResponse(error.error(), error.getMessage()));
    }

    private Mono<OAuth2TokenResponse> grant(MultiValueMap<String, String> form) {
        String grantType = form.getFirst("grant_type");
        String clientId = form.getFirst("client_id");
        if (AuthorizationService.GRANT_AUTHORIZATION_CODE.equals(grantType)) {
            return authorizationService.exchangeCode(clientId, form.getFirst("code"), form.getFirst("redirect_uri"),
                    form.getFirst("code_verifier"));
        }
        if (AuthorizationService.GRANT_REFRESH_TOKEN.equals(grantType)) {
            return authorizationService.refresh(clientId, form.getFirst("refresh_token"));
        }
        return Mono.error(new OAuth2Exception(OAuth2Error.UNSUPPORTED_GRANT_TYPE,
                "Supported grant types: authorization_code, refresh_token.",
                HttpStatus.BAD_REQUEST));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, NO_CACHE)
                .body(body);
    }
}
