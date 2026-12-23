package com.shopmcp.gateway.oauth2;

import com.shopmcp.gateway.client.GoogleOAuthClient;
import com.shopmcp.gateway.config.GoogleProperties;
import com.shopmcp.gateway.google.GoogleIdTokenVerifier;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

@Service
public class GoogleSignInService {

    private static final String SCOPE = "openid email profile";
    private static final String PROMPT = "select_account";

    private final GoogleProperties properties;
    private final AuthorizationStore store;
    private final GoogleOAuthClient googleClient;
    private final GoogleIdTokenVerifier verifier;
    private final AuthorizationService authorizationService;

    public GoogleSignInService(GoogleProperties properties, AuthorizationStore store, GoogleOAuthClient googleClient,
                               GoogleIdTokenVerifier verifier, AuthorizationService authorizationService) {
        this.properties = properties;
        this.store = store;
        this.googleClient = googleClient;
        this.verifier = verifier;
        this.authorizationService = authorizationService;
    }

    public boolean enabled() {
        return properties.enabled();
    }

    public String start(AuthorizationRequest request) {
        String codeVerifier = store.newId();
        String nonce = store.newId();
        String state = store.saveGoogleLogin(new GoogleLogin(request.id(), codeVerifier, nonce));
        return UriComponentsBuilder.fromUriString(properties.authorizationUri())
                .queryParam("response_type", "code")
                .queryParam("client_id", properties.clientId())
                .queryParam("redirect_uri", properties.redirectUri())
                .queryParam("scope", SCOPE)
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("code_challenge", Pkce.challengeOf(codeVerifier))
                .queryParam("code_challenge_method", Pkce.S256)
                .queryParam("prompt", PROMPT)
                .encode()
                .build()
                .toUriString();
    }

    public Optional<GoogleLogin> takeLogin(String state) {
        return store.takeGoogleLogin(state);
    }

    public Mono<String> complete(GoogleLogin login, String code) {
        return googleClient.exchangeCode(code, login.codeVerifier())
                .flatMap(idToken -> verifier.verify(idToken, login.nonce()))
                .flatMap(identity -> authorizationService.signInWithGoogle(login.requestId(), identity));
    }
}
