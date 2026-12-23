package com.shopmcp.gateway.oauth2;

import com.shopmcp.gateway.dto.request.SigninRequest;
import com.shopmcp.gateway.dto.response.TokenResponse;
import com.shopmcp.gateway.exception.ShopException;
import com.shopmcp.gateway.google.GoogleIdentity;
import com.shopmcp.gateway.service.AuthService;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

@Service
public class AuthorizationService {

    public static final String RESPONSE_TYPE_CODE = "code";
    public static final String GRANT_AUTHORIZATION_CODE = "authorization_code";
    public static final String GRANT_REFRESH_TOKEN = "refresh_token";
    private static final String AUTHORIZE_PATH = "/oauth2/authorize";
    private static final int MAX_STATE_LENGTH = 512;

    private final RegisteredClients clients;
    private final AuthorizationStore store;
    private final AuthService authService;

    public AuthorizationService(RegisteredClients clients, AuthorizationStore store, AuthService authService) {
        this.clients = clients;
        this.store = store;
        this.authService = authService;
    }

    public AuthorizationOutcome start(AuthorizationParameters parameters) {
        return clients.find(parameters.clientId())
                .map(client -> resolveRedirectUri(client, parameters.redirectUri())
                        .map(redirectUri -> validate(client, redirectUri, parameters))
                        .orElseGet(() -> new AuthorizationOutcome.Rejected(
                                "The redirect address is not registered for this application.")))
                .orElseGet(() -> new AuthorizationOutcome.Rejected("This application is not registered."));
    }

    public Mono<AuthorizationRequest> pending(String requestId) {
        return Mono.justOrEmpty(store.pending(requestId));
    }

    public Mono<String> signIn(String requestId, SigninRequest credentials) {
        return pending(requestId)
                .flatMap(request -> authService.signin(credentials).map(tokens -> approve(request, tokens)));
    }

    public Mono<String> signInWithGoogle(String requestId, GoogleIdentity identity) {
        return pending(requestId)
                .flatMap(request -> authService.signInWithGoogle(identity).map(tokens -> approve(request, tokens)));
    }

    public Mono<OAuth2TokenResponse> exchangeCode(String clientId, String code, String redirectUri,
                                                  String codeVerifier) {
        return Mono.defer(() -> redeem(clientId, code, redirectUri, codeVerifier));
    }

    private Mono<OAuth2TokenResponse> redeem(String clientId, String code, String redirectUri, String codeVerifier) {
        requireClient(clientId);
        if (code == null || codeVerifier == null || redirectUri == null) {
            return Mono.error(OAuth2Exception.invalidRequest("code, redirect_uri and code_verifier are required."));
        }
        AuthorizationGrant grant = store.redeemCode(code)
                .orElseThrow(() -> OAuth2Exception.invalidGrant("The authorization code is invalid or expired."));
        if (!grant.clientId().equals(clientId)) {
            return Mono.error(OAuth2Exception.invalidGrant("The authorization code was issued to another client."));
        }
        if (!grant.redirectUri().equals(redirectUri)) {
            return Mono.error(OAuth2Exception.invalidGrant("redirect_uri does not match the authorization request."));
        }
        if (!Pkce.matches(codeVerifier, grant.codeChallenge())) {
            return Mono.error(OAuth2Exception.invalidGrant("The code_verifier does not match the code_challenge."));
        }
        return Mono.just(toTokenResponse(grant.tokens()));
    }

    public Mono<OAuth2TokenResponse> refresh(String clientId, String refreshToken) {
        return Mono.defer(() -> {
            requireClient(clientId);
            if (refreshToken == null || refreshToken.isBlank()) {
                return Mono.error(OAuth2Exception.invalidRequest("refresh_token is required."));
            }
            return renew(refreshToken);
        });
    }

    private Mono<OAuth2TokenResponse> renew(String refreshToken) {
        return authService.refresh(refreshToken)
                .map(AuthorizationService::toTokenResponse)
                .onErrorMap(ShopException.class, error -> error.getStatus().is4xxClientError()
                        ? OAuth2Exception.invalidGrant(error.getMessage())
                        : new OAuth2Exception(OAuth2Error.TEMPORARILY_UNAVAILABLE, error.getMessage(),
                        HttpStatus.SERVICE_UNAVAILABLE));
    }

    public Optional<String> restartUri(String requestId) {
        return store.restart(requestId).map(AuthorizationService::authorizeUri);
    }

    public Optional<String> restartUriForGoogleState(String state) {
        return store.requestIdForGoogleState(state).flatMap(this::restartUri);
    }

    private static String authorizeUri(AuthorizationParameters parameters) {
        return UriComponentsBuilder.fromPath(AUTHORIZE_PATH)
                .queryParamIfPresent("response_type", Optional.ofNullable(parameters.responseType()))
                .queryParamIfPresent("client_id", Optional.ofNullable(parameters.clientId()))
                .queryParamIfPresent("redirect_uri", Optional.ofNullable(parameters.redirectUri()))
                .queryParamIfPresent("code_challenge", Optional.ofNullable(parameters.codeChallenge()))
                .queryParamIfPresent("code_challenge_method", Optional.ofNullable(parameters.codeChallengeMethod()))
                .queryParamIfPresent("state", Optional.ofNullable(parameters.state()))
                .encode().build().toUriString();
    }

    public Mono<String> cancel(String requestId) {
        return Mono.justOrEmpty(store.takePending(requestId))
                .doOnNext(request -> store.forgetRestart(request.id()))
                .map(request -> errorLocation(request.redirectUri(), OAuth2Error.ACCESS_DENIED,
                        "The user cancelled the sign-in.", request.state()));
    }

    private String approve(AuthorizationRequest request, TokenResponse tokens) {
        store.takePending(request.id());
        store.forgetRestart(request.id());
        String code = store.issueCode(new AuthorizationGrant(request.clientId(), request.redirectUri(),
                request.codeChallenge(), tokens));
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put(RESPONSE_TYPE_CODE, code);
        if (request.state() != null) {
            parameters.put("state", request.state());
        }
        return withQuery(request.redirectUri(), parameters);
    }

    private AuthorizationOutcome validate(OAuth2Properties.RegisteredClient client, String redirectUri,
                                          AuthorizationParameters parameters) {
        if (parameters.state() != null && parameters.state().length() > MAX_STATE_LENGTH) {
            return new AuthorizationOutcome.Rejected("The state parameter is too long.");
        }
        if (!RESPONSE_TYPE_CODE.equals(parameters.responseType())) {
            return redirectError(redirectUri, OAuth2Error.UNSUPPORTED_RESPONSE_TYPE,
                    "Only response_type=code is supported.", parameters.state());
        }
        if (!Pkce.S256.equals(parameters.codeChallengeMethod()) || !Pkce.isValidChallenge(parameters.codeChallenge())) {
            return redirectError(redirectUri, OAuth2Error.INVALID_REQUEST,
                    "A code_challenge with code_challenge_method=S256 is required.", parameters.state());
        }
        AuthorizationRequest request = new AuthorizationRequest(store.newId(), client.clientId(), client.name(),
                redirectUri, parameters.codeChallenge(), parameters.state(), client.signIn());
        store.savePending(request, parameters);
        return new AuthorizationOutcome.Accepted(request);
    }

    private void requireClient(String clientId) {
        if (clients.find(clientId).isEmpty()) {
            throw new OAuth2Exception(OAuth2Error.INVALID_CLIENT, "Unknown client_id.", HttpStatus.UNAUTHORIZED);
        }
    }

    private static Optional<String> resolveRedirectUri(OAuth2Properties.RegisteredClient client, String requested) {
        List<String> registered = client.redirectUris();
        if (requested == null) {
            return registered.size() == 1 ? Optional.of(registered.getFirst()) : Optional.empty();
        }
        return registered.contains(requested) ? Optional.of(requested) : Optional.empty();
    }

    private static AuthorizationOutcome redirectError(String redirectUri, String error, String description,
                                                      String state) {
        return new AuthorizationOutcome.Redirect(errorLocation(redirectUri, error, description, state));
    }

    private static String errorLocation(String redirectUri, String error, String description, String state) {
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("error", error);
        parameters.put("error_description", description);
        if (state != null) {
            parameters.put("state", state);
        }
        return withQuery(redirectUri, parameters);
    }

    private static String withQuery(String uri, Map<String, String> parameters) {
        String query = parameters.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
        return uri + (uri.contains("?") ? "&" : "?") + query;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static OAuth2TokenResponse toTokenResponse(TokenResponse tokens) {
        return new OAuth2TokenResponse(tokens.accessToken(), tokens.tokenType(), tokens.expiresIn(),
                tokens.refreshToken());
    }
}
