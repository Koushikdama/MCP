package com.shopmcp.gateway.service;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.gateway.dto.request.SigninRequest;
import com.shopmcp.gateway.dto.request.SignupRequest;
import com.shopmcp.gateway.exception.ShopException;
import com.shopmcp.gateway.support.AuthBackend;
import com.shopmcp.gateway.support.AuthTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import reactor.test.StepVerifier;

class AuthServiceTest extends AuthTestBase {

    private static final SigninRequest CREDENTIALS = new SigninRequest(" Asha@Example.com ", "Secret#2024");

    @Autowired
    private AuthService authService;

    @Test
    void signinReturnsFirebaseTokensAndTheProfile() {
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionEstablished(backend, false);

        StepVerifier.create(authService.signin(CREDENTIALS))
                .assertNext(tokens -> {
                    assertThat(tokens.accessToken()).isEqualTo("id-token-1");
                    assertThat(tokens.refreshToken()).isEqualTo("refresh-1");
                    assertThat(tokens.user().id()).isEqualTo(AuthBackend.USER_ID);
                })
                .verifyComplete();

        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.SIGN_IN_PATH))
                .withQueryParam("key", equalTo("test-api-key"))
                .withRequestBody(equalToJson("{\"email\":\"asha@example.com\",\"password\":\"Secret#2024\","
                        + "\"returnSecureToken\":true}")));
        backend.verify(postRequestedFor(urlEqualTo(AuthBackend.SESSIONS_PATH))
                .withHeader("X-Internal-Token", absent())
                .withRequestBody(equalToJson("{\"userId\":\"" + AuthBackend.USER_ID + "\",\"signIn\":true}")));
    }

    @Test
    void signinRefreshesTheTokenWhenClaimsChanged() {
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionEstablished(backend, true);
        AuthBackend.firebaseRefreshes(backend, "id-token-2");

        StepVerifier.create(authService.signin(CREDENTIALS).map(tokens -> tokens.accessToken()))
                .expectNext("id-token-2")
                .verifyComplete();
    }

    @Test
    void wrongPasswordIsInvalidCredentials() {
        AuthBackend.firebaseRejects(backend, "INVALID_LOGIN_CREDENTIALS");

        expectCode(CREDENTIALS, "INVALID_CREDENTIALS");
    }

    @Test
    void tooManyAttemptsIsAccountLocked() {
        AuthBackend.firebaseRejects(backend, "TOO_MANY_ATTEMPTS_TRY_LATER : Try again later");

        expectCode(CREDENTIALS, "ACCOUNT_LOCKED");
    }

    @Test
    void firebaseAccountWithoutProfileIsInvalidCredentials() {
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionRejected(backend, 404, "USER_NOT_FOUND");

        expectCode(CREDENTIALS, "INVALID_CREDENTIALS");
    }

    @Test
    void disabledAccountProblemIsPassedThrough() {
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionRejected(backend, 403, "ACCOUNT_DISABLED");

        expectCode(CREDENTIALS, "ACCOUNT_DISABLED");
    }

    @Test
    void firebaseServerErrorIsUnavailable() {
        backend.stubFor(post(urlPathEqualTo(AuthBackend.SIGN_IN_PATH)).willReturn(aResponse().withStatus(500)));

        expectCode(CREDENTIALS, "DOWNSTREAM_UNAVAILABLE");
    }

    @Test
    void userServiceDownIsUnavailable() {
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionRejected(backend, 503, "DOWNSTREAM_UNAVAILABLE");

        expectCode(CREDENTIALS, "DOWNSTREAM_UNAVAILABLE");
    }

    @Test
    void signupCreatesTheAccountWithANormalizedEmail() {
        AuthBackend.accountCreated(backend);

        StepVerifier.create(authService.signup(new SignupRequest("Asha", null, "ASHA@example.com", "Secret#2024",
                        null)).map(account -> account.userId()))
                .expectNext(AuthBackend.USER_ID)
                .verifyComplete();

        backend.verify(postRequestedFor(urlEqualTo(AuthBackend.ACCOUNTS_PATH))
                .withHeader("X-Internal-Token", absent())
                .withRequestBody(equalToJson("{\"firstName\":\"Asha\",\"email\":\"asha@example.com\","
                        + "\"password\":\"Secret#2024\"}", true, true)));
    }

    @Test
    void signupConflictIsPassedThrough() {
        AuthBackend.accountRejected(backend, 409, "EMAIL_ALREADY_EXISTS");

        StepVerifier.create(authService.signup(new SignupRequest("Asha", null, "asha@example.com", "Secret#2024",
                        null)))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error)
                        .getCode()).isEqualTo("EMAIL_ALREADY_EXISTS"))
                .verify();
    }

    @Test
    void refreshDoesNotRecordALogin() {
        AuthBackend.firebaseRefreshes(backend, "id-token-3");
        AuthBackend.sessionEstablished(backend, false);

        StepVerifier.create(authService.refresh("refresh-1").map(tokens -> tokens.accessToken()))
                .expectNext("id-token-3")
                .verifyComplete();

        backend.verify(postRequestedFor(urlEqualTo(AuthBackend.SESSIONS_PATH))
                .withRequestBody(equalToJson("{\"userId\":\"" + AuthBackend.USER_ID + "\",\"signIn\":false}")));
    }

    @Test
    void expiredRefreshTokenIsRejected() {
        backend.stubFor(post(urlPathEqualTo(AuthBackend.TOKEN_PATH))
                .willReturn(aResponse().withStatus(400)
                        .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .withBody("{\"error\":{\"code\":400,\"message\":\"TOKEN_EXPIRED\"}}")));

        StepVerifier.create(authService.refresh("old"))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error)
                        .getCode()).isEqualTo("INVALID_REFRESH_TOKEN"))
                .verify();
    }

    private void expectCode(SigninRequest credentials, String code) {
        StepVerifier.create(authService.signin(credentials))
                .expectErrorSatisfies(error -> assertThat(((ShopException) error)
                        .getCode()).isEqualTo(code))
                .verify();
    }
}
