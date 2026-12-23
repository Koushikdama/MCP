package com.shopmcp.gateway.controller;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.gateway.support.AuthBackend;
import com.shopmcp.gateway.support.AuthTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

class AuthControllerTest extends AuthTestBase {

    private static final String SIGNUP = "{\"firstName\":\"Asha\",\"lastName\":\"Rao\",\"email\":\"Asha@Example.com\","
            + "\"password\":\"Secret#2024\"}";
    private static final String REVOCATIONS_PATH = "/internal/auth/users/" + AuthBackend.USER_ID + "/revocations";

    @Test
    void meReturnsTheCallerWithEffectivePermissions() {
        webTestClient.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(AuthBackend.USER_ID)
                .jsonPath("$.email").isEqualTo(AuthBackend.EMAIL)
                .jsonPath("$.roles[0]").isEqualTo("USER")
                .jsonPath("$.permissions[?(@ == 'cart:manage:own')]").exists()
                .jsonPath("$.permissions[?(@ == 'orders:read')]").doesNotExist();
    }

    @Test
    void meRequiresAToken() {
        webTestClient.get().uri("/api/auth/me")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void logoutRevokesTheCallersSessions() {
        backend.stubFor(post(urlEqualTo(REVOCATIONS_PATH)).willReturn(aResponse().withStatus(204)));

        webTestClient.post().uri("/api/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isNoContent();

        backend.verify(postRequestedFor(urlEqualTo(REVOCATIONS_PATH))
                .withHeader("X-Internal-Token", absent()));
    }

    @Test
    void logoutRequiresAToken() {
        webTestClient.post().uri("/api/auth/logout")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void jsonSigninEndpointsNoLongerExist() {
        for (String path : new String[] {"/api/auth/signin", "/api/auth/refresh", "/api/auth/signout"}) {
            webTestClient.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{}")
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
        backend.verify(0, postRequestedFor(urlEqualTo(AuthBackend.ACCOUNTS_PATH)));
    }

    @Test
    void signupCreatesTheAccountAndSendsTheVerificationEmail() {
        AuthBackend.accountCreated(backend);
        AuthBackend.firebaseAccepts(backend, "id-token-new");
        AuthBackend.verificationEmailSent(backend);

        webTestClient.post().uri("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGNUP)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(AuthBackend.USER_ID)
                .jsonPath("$.emailVerified").isEqualTo(false)
                .jsonPath("$.verificationEmailSent").isEqualTo(true);

        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.SEND_OOB_CODE_PATH))
                .withRequestBody(equalToJson("{\"requestType\":\"VERIFY_EMAIL\",\"idToken\":\"id-token-new\"}", true, true)));
        backend.verify(0, postRequestedFor(urlEqualTo(AuthBackend.SESSIONS_PATH)));
    }

    @Test
    void signupStillSucceedsWhenTheEmailCannotBeSent() {
        AuthBackend.accountCreated(backend);
        AuthBackend.firebaseAccepts(backend, "id-token-new");

        webTestClient.post().uri("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGNUP)
                .exchange()
                .expectStatus().isCreated()
                .expectBody().jsonPath("$.verificationEmailSent").isEqualTo(false);
    }

    @Test
    void signupValidatesTheBody() {
        webTestClient.post().uri("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"firstName\":\"Asha\",\"email\":\"not-an-email\",\"password\":\"Secret#2024\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
        backend.verify(0, postRequestedFor(urlEqualTo(AuthBackend.ACCOUNTS_PATH)));
    }

    @Test
    void signupConflictIsPassedThrough() {
        AuthBackend.accountRejected(backend, 409, "EMAIL_ALREADY_EXISTS");

        webTestClient.post().uri("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SIGNUP)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("EMAIL_ALREADY_EXISTS");
    }

    @Test
    void verificationEmailCanBeResent() {
        AuthBackend.firebaseAccepts(backend, "id-token-again");
        AuthBackend.verificationEmailSent(backend);

        webTestClient.post().uri("/api/auth/signup/verification-email")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"Asha@Example.com\",\"password\":\"Secret#2024\"}")
                .exchange()
                .expectStatus().isAccepted();

        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.SEND_OOB_CODE_PATH))
                .withRequestBody(equalToJson("{\"requestType\":\"VERIFY_EMAIL\",\"idToken\":\"id-token-again\"}",
                        true, true)));
    }

    @Test
    void resendWithAWrongPasswordIsRejected() {
        AuthBackend.firebaseRejects(backend, "INVALID_LOGIN_CREDENTIALS");

        webTestClient.post().uri("/api/auth/signup/verification-email")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"asha@example.com\",\"password\":\"wrong\"}")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_CREDENTIALS");
        backend.verify(0, postRequestedFor(urlPathEqualTo(AuthBackend.SEND_OOB_CODE_PATH)));
    }

    @Test
    void apiDocsShowOnlyTheSessionEndpointsAndOfferPkceSignIn() {
        Map<String, Object> docs = webTestClient.get().uri("/v3/api-docs")
                .exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {
                })
                .returnResult().getResponseBody();

        assertThat(docs).isNotNull();
        assertThat(((Map<?, ?>) docs.get("paths")).keySet().stream().map(Object::toString).toList())
                .containsExactlyInAnyOrder("/api/auth/signup", "/api/auth/signup/verification-email",
                        "/api/auth/me", "/api/auth/logout");
        webTestClient.get().uri("/v3/api-docs")
                .exchange()
                .expectBody()
                .jsonPath("$.components.securitySchemes.oauth2.flows.authorizationCode.authorizationUrl")
                .isEqualTo("/oauth2/authorize")
                .jsonPath("$.components.securitySchemes.oauth2.flows.authorizationCode.tokenUrl")
                .isEqualTo("/oauth2/token")
                .jsonPath("$.paths['/api/auth/me'].get.security[*].oauth2").exists()
                .jsonPath("$.paths['/api/auth/me'].get.security[*].bearerAuth").exists()
                .jsonPath("$.paths['/api/auth/me'].get.parameters").doesNotExist()
                .jsonPath("$.paths['/api/auth/logout'].post.parameters").doesNotExist()
                .jsonPath("$.paths['/api/auth/signup'].post.security").doesNotExist();
    }
}
