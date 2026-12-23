package com.shopmcp.gateway.client;

import com.shopmcp.gateway.client.dto.ActionCodeResponse;
import com.shopmcp.gateway.client.dto.FirebaseSession;
import com.shopmcp.gateway.client.dto.IdentityErrorResponse;
import com.shopmcp.gateway.client.dto.OobCodeRequest;
import com.shopmcp.gateway.client.dto.SecureTokenResponse;
import com.shopmcp.gateway.client.dto.SendOobCodeRequest;
import com.shopmcp.gateway.client.dto.SignInWithCustomTokenRequest;
import com.shopmcp.gateway.client.dto.SignInWithCustomTokenResponse;
import com.shopmcp.gateway.client.dto.SignInWithPasswordRequest;
import com.shopmcp.gateway.client.dto.SignInWithPasswordResponse;
import com.shopmcp.gateway.config.FirebaseAuthProperties;
import com.shopmcp.gateway.exception.DownstreamUnavailableException;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import io.netty.channel.ChannelOption;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

@Component
public class IdentityToolkitClient {

    public static final String SERVICE_NAME = "firebase-auth";
    private static final int CONNECT_TIMEOUT_MILLIS = 1_000;
    private static final String SIGN_IN_PATH = "/v1/accounts:signInWithPassword";
    private static final String TOKEN_PATH = "/v1/token";
    private static final String SEND_OOB_CODE_PATH = "/v1/accounts:sendOobCode";
    private static final String CUSTOM_TOKEN_PATH = "/v1/accounts:signInWithCustomToken";
    private static final String CHECK_ACTION_CODE_PATH = "/v1/accounts:resetPassword";
    private static final String APPLY_ACTION_CODE_PATH = "/v1/accounts:update";
    private static final String EXPIRED_OOB_CODE = "EXPIRED_OOB_CODE";
    private static final String API_KEY_PARAMETER = "key";
    private static final String GRANT_TYPE = "grant_type";
    private static final String REFRESH_TOKEN = "refresh_token";
    private static final String UNKNOWN_CODE = "UNKNOWN";
    private static final String USER_DISABLED = "USER_DISABLED";
    private static final String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS_TRY_LATER";
    private static final Set<String> INVALID_CREDENTIAL_CODES = Set.of("INVALID_LOGIN_CREDENTIALS",
            "EMAIL_NOT_FOUND", "INVALID_PASSWORD", "INVALID_EMAIL", "MISSING_PASSWORD");
    private static final Set<String> INVALID_REFRESH_CODES = Set.of("TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN",
            "USER_NOT_FOUND", "INVALID_GRANT_TYPE", "MISSING_REFRESH_TOKEN");

    private final WebClient identityToolkit;
    private final WebClient secureToken;
    private final FirebaseAuthProperties properties;

    public IdentityToolkitClient(ObjectProvider<WebClient.Builder> builder, FirebaseAuthProperties properties) {
        WebClient.Builder base = builder.getIfAvailable(WebClient::builder).clone()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
                        .responseTimeout(properties.timeout())));
        this.identityToolkit = base.clone().baseUrl(properties.identityToolkitUrl()).build();
        this.secureToken = base.clone().baseUrl(properties.secureTokenUrl()).build();
        this.properties = properties;
    }

    public Mono<FirebaseSession> signInWithPassword(String email, String password) {
        Mono<FirebaseSession> call = identityToolkit.post()
                .uri(uri -> uri.path(SIGN_IN_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey()).build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SignInWithPasswordRequest(email, password, true))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::signInError))
                .onStatus(HttpStatusCode::is5xxServerError, IdentityToolkitClient::unavailable)
                .bodyToMono(SignInWithPasswordResponse.class)
                .map(response -> new FirebaseSession(response.localId(), response.idToken(),
                        response.refreshToken(), Long.parseLong(response.expiresIn())));
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<FirebaseSession> refresh(String refreshToken) {
        Mono<FirebaseSession> call = secureToken.post()
                .uri(uri -> uri.path(TOKEN_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey()).build())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(GRANT_TYPE, REFRESH_TOKEN).with(REFRESH_TOKEN, refreshToken))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::refreshError))
                .onStatus(HttpStatusCode::is5xxServerError, IdentityToolkitClient::unavailable)
                .bodyToMono(SecureTokenResponse.class)
                .map(response -> new FirebaseSession(response.userId(), response.idToken(),
                        response.refreshToken(), Long.parseLong(response.expiresIn())));
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<Void> sendEmailVerification(String idToken, String continueUrl) {
        Mono<Void> call = identityToolkit.post()
                .uri(uri -> uri.path(SEND_OOB_CODE_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey()).build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SendOobCodeRequest(SendOobCodeRequest.VERIFY_EMAIL, idToken, continueUrl))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::verificationError))
                .onStatus(HttpStatusCode::is5xxServerError, IdentityToolkitClient::unavailable)
                .toBodilessEntity()
                .then();
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<ActionCodeResponse> checkActionCode(String oobCode) {
        Mono<ActionCodeResponse> call = identityToolkit.post()
                .uri(uri -> uri.path(CHECK_ACTION_CODE_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey())
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new OobCodeRequest(oobCode))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::actionCodeError))
                .onStatus(HttpStatusCode::is5xxServerError, IdentityToolkitClient::unavailable)
                .bodyToMono(ActionCodeResponse.class);
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<Void> applyActionCode(String oobCode) {
        Mono<Void> call = identityToolkit.post()
                .uri(uri -> uri.path(APPLY_ACTION_CODE_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey())
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new OobCodeRequest(oobCode))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::actionCodeError))
                .onStatus(HttpStatusCode::is5xxServerError, IdentityToolkitClient::unavailable)
                .toBodilessEntity()
                .then();
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    public Mono<FirebaseSession> signInWithCustomToken(String customToken, String uid) {
        Mono<FirebaseSession> call = identityToolkit.post()
                .uri(uri -> uri.path(CUSTOM_TOKEN_PATH).queryParam(API_KEY_PARAMETER, properties.apiKey()).build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SignInWithCustomTokenRequest(customToken, true))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError,
                        response -> errorCode(response).map(IdentityToolkitClient::signInError))
                .onStatus(HttpStatusCode::is5xxServerError, IdentityToolkitClient::unavailable)
                .bodyToMono(SignInWithCustomTokenResponse.class)
                .map(response -> new FirebaseSession(uid, response.idToken(), response.refreshToken(),
                        Long.parseLong(response.expiresIn())));
        return DownstreamErrors.guard(SERVICE_NAME, call, properties.timeout());
    }

    private static Mono<String> errorCode(ClientResponse response) {
        return response.bodyToMono(IdentityErrorResponse.class)
                .flatMap(body -> Mono.justOrEmpty(body.code()))
                .onErrorResume(error -> Mono.empty())
                .defaultIfEmpty(UNKNOWN_CODE);
    }

    private static Mono<DownstreamUnavailableException> unavailable(ClientResponse response) {
        return response.releaseBody().thenReturn(new DownstreamUnavailableException(SERVICE_NAME, null));
    }

    static ShopException signInError(String code) {
        if (INVALID_CREDENTIAL_CODES.contains(code)) {
            return new ShopException(ErrorCode.INVALID_CREDENTIALS, "The email or password is incorrect.");
        }
        if (USER_DISABLED.equals(code)) {
            return new ShopException(ErrorCode.ACCOUNT_DISABLED, "This account is disabled.");
        }
        if (TOO_MANY_ATTEMPTS.equals(code)) {
            return new ShopException(ErrorCode.ACCOUNT_LOCKED,
                    "Too many failed sign-in attempts. Try again later.");
        }
        return new ShopException(ErrorCode.IDENTITY_PROVIDER_ERROR,
                "The identity provider rejected the sign-in request.");
    }

    static ShopException verificationError(String code) {
        if (code.startsWith(TOO_MANY_ATTEMPTS)) {
            return new ShopException(ErrorCode.RATE_LIMITED,
                    "Too many verification emails were requested. Try again later.");
        }
        return new ShopException(ErrorCode.IDENTITY_PROVIDER_ERROR,
                "The identity provider could not send the verification email.");
    }

    static ShopException actionCodeError(String code) {
        if (EXPIRED_OOB_CODE.equals(code)) {
            return new ShopException(ErrorCode.VERIFICATION_LINK_EXPIRED, "The verification link has expired.");
        }
        return new ShopException(ErrorCode.VERIFICATION_LINK_INVALID,
                "The verification link is invalid or was already used.");
    }

    static ShopException refreshError(String code) {
        if (INVALID_REFRESH_CODES.contains(code)) {
            return new ShopException(ErrorCode.INVALID_REFRESH_TOKEN, "The refresh token is invalid or expired.");
        }
        if (USER_DISABLED.equals(code)) {
            return new ShopException(ErrorCode.ACCOUNT_DISABLED, "This account is disabled.");
        }
        return new ShopException(ErrorCode.IDENTITY_PROVIDER_ERROR,
                "The identity provider rejected the token refresh request.");
    }
}
