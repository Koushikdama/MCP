package com.shopmcp.user.client;

import com.shopmcp.user.client.dto.FirebaseSession;
import com.shopmcp.user.client.dto.IdentityErrorResponse;
import com.shopmcp.user.client.dto.SignInWithPasswordRequest;
import com.shopmcp.user.client.dto.SignInWithPasswordResponse;
import com.shopmcp.user.config.FirebaseAuthProperties;
import com.shopmcp.user.exception.AccountDisabledException;
import com.shopmcp.user.exception.AccountLockedException;
import com.shopmcp.user.exception.IdentityProviderException;
import com.shopmcp.user.exception.InvalidCredentialsException;
import io.netty.channel.ChannelOption;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

@Component
public class IdentityToolkitClient {

    public static final String SERVICE_NAME = "firebase-auth";
    private static final int CONNECT_TIMEOUT_MILLIS = 1_000;
    private static final String SIGN_IN_PATH = "/v1/accounts:signInWithPassword";
    private static final String API_KEY_PARAMETER = "key";
    private static final String UNKNOWN_CODE = "UNKNOWN";
    private static final String USER_DISABLED = "USER_DISABLED";
    private static final String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS_TRY_LATER";
    private static final Set<String> INVALID_CREDENTIAL_CODES = Set.of("INVALID_LOGIN_CREDENTIALS",
            "EMAIL_NOT_FOUND", "INVALID_PASSWORD", "INVALID_EMAIL", "MISSING_PASSWORD");

    private final WebClient identityToolkit;
    private final FirebaseAuthProperties properties;
    private final DownstreamGuard downstreamGuard;

    public IdentityToolkitClient(ObjectProvider<WebClient.Builder> builder, FirebaseAuthProperties properties,
                                 DownstreamGuard downstreamGuard) {
        this.identityToolkit = builder.getIfAvailable(WebClient::builder).clone()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
                        .responseTimeout(properties.timeout())))
                .baseUrl(properties.identityToolkitUrl())
                .build();
        this.properties = properties;
        this.downstreamGuard = downstreamGuard;
    }

    public Mono<FirebaseSession> signInWithPassword(String email, String password) {
        Mono<FirebaseSession> call = identityToolkit.post()
                .uri(uri -> uri.path(SIGN_IN_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey()).build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SignInWithPasswordRequest(email, password, true))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::signInError))
                .bodyToMono(SignInWithPasswordResponse.class)
                .map(response -> new FirebaseSession(response.localId(), response.idToken(),
                        response.refreshToken(), Long.parseLong(response.expiresIn())));
        return downstreamGuard.write(SERVICE_NAME, call, properties.timeout());
    }

    private static Mono<String> errorCode(ClientResponse response) {
        return response.bodyToMono(IdentityErrorResponse.class)
                .flatMap(body -> Mono.justOrEmpty(body.code()))
                .onErrorResume(error -> Mono.empty())
                .defaultIfEmpty(UNKNOWN_CODE);
    }

    static RuntimeException signInError(String code) {
        if (INVALID_CREDENTIAL_CODES.contains(code)) {
            return new InvalidCredentialsException();
        }
        if (USER_DISABLED.equals(code)) {
            return new AccountDisabledException();
        }
        if (TOO_MANY_ATTEMPTS.equals(code)) {
            return new AccountLockedException();
        }
        return new IdentityProviderException("The identity provider rejected the sign-in request.", null);
    }
}
