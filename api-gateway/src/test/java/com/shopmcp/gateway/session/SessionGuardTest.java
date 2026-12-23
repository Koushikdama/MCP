package com.shopmcp.gateway.session;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.shopmcp.gateway.support.AuthBackend;
import com.shopmcp.gateway.support.AuthTestBase;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

class SessionGuardTest extends AuthTestBase {

    private static final String REVOCATIONS_PATH = "/internal/auth/users/" + AuthBackend.USER_ID + "/revocations";
    private static final long ONE_MINUTE = 60;

    @Test
    void tokenFromBeforeTheLastLogoutIsRejected() {
        AuthBackend.sessionStatus(backend, Instant.now().getEpochSecond() + ONE_MINUTE, false);

        me().expectStatus().isUnauthorized()
                .expectHeader().valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .expectBody()
                .jsonPath("$.code").isEqualTo("TOKEN_REVOKED")
                .jsonPath("$.detail").isEqualTo("The access token was revoked. Sign in again.");
    }

    @Test
    void tokenFromAfterTheLastLogoutIsAccepted() {
        AuthBackend.sessionStatus(backend, Instant.now().getEpochSecond() - ONE_MINUTE, false);

        me().expectStatus().isOk();
    }

    @Test
    void disabledAccountIsRejected() {
        AuthBackend.sessionStatus(backend, 0, true);

        me().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("TOKEN_REVOKED");
    }

    @Test
    void deletedUserIsRejected() {
        AuthBackend.sessionStatusRejected(backend, 404, "USER_NOT_FOUND");

        me().expectStatus().isUnauthorized();
    }

    @Test
    void signedTokenIsStillAcceptedWhileUserServiceIsDown() {
        AuthBackend.sessionStatusRejected(backend, 503, "DOWNSTREAM_UNAVAILABLE");

        me().expectStatus().isOk();
    }

    @Test
    void statusIsCachedBetweenRequests() {
        me().expectStatus().isOk();
        me().expectStatus().isOk();

        backend.verify(1, getRequestedFor(urlPathMatching(AuthBackend.SESSION_STATUS_PATHS)));
    }

    @Test
    void logoutRejectsTheSameTokenImmediately() {
        me().expectStatus().isOk();
        backend.stubFor(post(urlPathEqualTo(REVOCATIONS_PATH)).willReturn(WireMock.noContent()));
        webTestClient.post().uri("/api/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange()
                .expectStatus().isNoContent();
        AuthBackend.sessionStatus(backend, Instant.now().getEpochSecond() + 1, false);

        me().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("TOKEN_REVOKED");
    }

    @Test
    void newSessionReplacesTheCachedStatus() {
        AuthBackend.sessionStatus(backend, 0, true);
        me().expectStatus().isUnauthorized();
        AuthBackend.sessionStatus(backend, 0, false);
        AuthBackend.firebaseRefreshes(backend, "id-token-5");
        AuthBackend.sessionEstablished(backend, false);

        webTestClient.post().uri("/oauth2/token")
                .body(BodyInserters.fromFormData("grant_type", "refresh_token")
                        .with("refresh_token", "refresh-1")
                        .with("client_id", "shopmcp-web"))
                .exchange()
                .expectStatus().isOk();

        me().expectStatus().isOk();
    }

    private WebTestClient.ResponseSpec me() {
        return webTestClient.get().uri("/api/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER_TOKEN)
                .exchange();
    }
}
