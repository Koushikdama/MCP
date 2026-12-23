package com.shopmcp.gateway.oauth2;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.gateway.support.AuthBackend;
import com.shopmcp.gateway.support.AuthTestBase;
import com.shopmcp.gateway.support.GoogleStub;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.util.UriComponentsBuilder;

class GoogleSignInTest extends AuthTestBase {

    private static final String CLIENT_ID = "shopmcp-web";
    private static final String REDIRECT_URI = "http://localhost:5173/oauth2/callback";
    private static final String SWAGGER_CLIENT_ID = "shopmcp-swagger";
    private static final String SWAGGER_REDIRECT_URI = "http://localhost:8080/swagger-ui/oauth2-redirect.html";
    private static final String VERIFIER = "k3vQ9pR2sT8uV1wX4yZ7aB0cD3eF6gH9iJ2kL5mN8oP1qR4sT7uV0wX3yZ6";
    private static final Pattern REQUEST_ID = Pattern.compile("name=\"request_id\" value=\"([^\"]+)\"");

    @Test
    void signinPageOffersGoogle() {
        String page = authorizePage();

        assertThat(page).contains("Continue with Google").contains("/oauth2/google?request_id=");
    }

    @Test
    void googleRedirectCarriesPkceStateAndNonce() {
        Map<String, String> query = googleRedirect(requestId(authorizePage()));

        assertThat(query).containsEntry("client_id", GoogleStub.CLIENT_ID)
                .containsEntry("redirect_uri", GoogleStub.REDIRECT_URI)
                .containsEntry("response_type", "code")
                .containsEntry("code_challenge_method", "S256")
                .containsEntry("scope", "openid email profile")
                .containsKeys("state", "nonce", "code_challenge");
    }

    @Test
    void googleSignInIssuesAShopmcpCodeForTheFirebaseSession() {
        Map<String, String> google = googleRedirect(requestId(authorizePage()));
        GoogleStub.issuesIdToken(backend, google.get("nonce"), GoogleStub.CLIENT_ID, true);
        AuthBackend.federatedSession(backend, true);
        AuthBackend.customTokenAccepted(backend, "id-token-google");

        URI callback = callback(google.get("state"), "google-code")
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();

        assertThat(callback.toString()).startsWith(REDIRECT_URI + "?code=");
        webTestClient.post().uri("/oauth2/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("grant_type", "authorization_code")
                        .with("client_id", CLIENT_ID)
                        .with("redirect_uri", REDIRECT_URI)
                        .with("code_verifier", VERIFIER)
                        .with("code", query(callback).get("code")))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.access_token").isEqualTo("id-token-google");
        backend.verify(postRequestedFor(urlEqualTo(GoogleStub.TOKEN_PATH))
                .withRequestBody(containing("code=google-code"))
                .withRequestBody(containing("code_verifier=")));
        backend.verify(postRequestedFor(urlEqualTo(AuthBackend.FEDERATED_SESSIONS_PATH))
                .withHeader("X-Internal-Token", absent())
                .withRequestBody(equalToJson("{\"provider\":\"google.com\",\"subject\":\"" + GoogleStub.SUBJECT
                        + "\",\"email\":\"asha@example.com\",\"emailVerified\":true,\"firstName\":\"Asha\","
                        + "\"lastName\":\"Rao\"}")));
        backend.verify(postRequestedFor(urlPathEqualTo(AuthBackend.CUSTOM_TOKEN_PATH))
                .withRequestBody(equalToJson("{\"token\":\"custom-token-1\",\"returnSecureToken\":true}")));
    }

    @Test
    void idTokenWithAnotherNonceIsRejected() {
        Map<String, String> google = googleRedirect(requestId(authorizePage()));
        GoogleStub.issuesIdToken(backend, "another-nonce", GoogleStub.CLIENT_ID, true);

        callback(google.get("state"), "google-code")
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("Google returned an invalid identity token."));
        backend.verify(0, postRequestedFor(urlEqualTo(AuthBackend.FEDERATED_SESSIONS_PATH)));
    }

    @Test
    void idTokenForAnotherApplicationIsRejected() {
        Map<String, String> google = googleRedirect(requestId(authorizePage()));
        GoogleStub.issuesIdToken(backend, google.get("nonce"), "someone-else.apps.googleusercontent.com", true);

        callback(google.get("state"), "google-code")
                .expectStatus().isBadRequest();
        backend.verify(0, postRequestedFor(urlEqualTo(AuthBackend.FEDERATED_SESSIONS_PATH)));
    }

    @Test
    void unverifiedGoogleEmailIsShownOnThePage() {
        Map<String, String> google = googleRedirect(requestId(authorizePage()));
        GoogleStub.issuesIdToken(backend, google.get("nonce"), GoogleStub.CLIENT_ID, false);
        AuthBackend.federatedSessionRejected(backend, 403, "EMAIL_NOT_VERIFIED");

        callback(google.get("state"), "google-code")
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("Google has not verified the email address").doesNotContain("when you signed up"));
    }

    @Test
    void cancelledGoogleSignInReturnsToTheSigninPage() {
        Map<String, String> google = googleRedirect(requestId(authorizePage()));

        webTestClient.get().uri("/oauth2/google/callback?error=access_denied&state=" + google.get("state"))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("Google sign-in was cancelled.").contains("Continue with Google"));
    }

    @Test
    void callbackStateIsSingleUse() {
        Map<String, String> google = googleRedirect(requestId(authorizePage()));
        webTestClient.get().uri("/oauth2/google/callback?error=access_denied&state=" + google.get("state"))
                .exchange()
                .expectStatus().isOk();

        callback(google.get("state"), "google-code")
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body).contains("has expired"));
    }

    @Test
    void unknownStateShowsTheExpiredPage() {
        callback("unknown-state", "google-code")
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body).contains("has expired"));
    }

    @Test
    void passwordSigninOfAnUnverifiedAccountExplainsWhy() {
        String requestId = requestId(authorizePage());
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionRejected(backend, 403, "EMAIL_NOT_VERIFIED");

        webTestClient.post().uri("/oauth2/authorize")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("request_id", requestId)
                        .with("email", AuthBackend.EMAIL)
                        .with("password", "Secret#2024"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body).contains("Verify your email address"));
    }

    @Test
    void googleOnlyClientGoesStraightToGoogle() {
        Map<String, String> query = query(swaggerAuthorize());

        assertThat(query).containsEntry("client_id", GoogleStub.CLIENT_ID)
                .containsEntry("prompt", "select_account")
                .containsKeys("state", "nonce", "code_challenge");
    }

    @Test
    void googleOnlyClientSignsInWithoutTheShopmcpPage() {
        Map<String, String> google = query(swaggerAuthorize());
        GoogleStub.issuesIdToken(backend, google.get("nonce"), GoogleStub.CLIENT_ID, true);
        AuthBackend.federatedSession(backend, true);
        AuthBackend.customTokenAccepted(backend, "id-token-google");

        URI callback = callback(google.get("state"), "google-code")
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();

        assertThat(callback.toString()).startsWith(SWAGGER_REDIRECT_URI + "?code=");
    }

    @Test
    void cancellingGoogleReturnsAccessDeniedToAGoogleOnlyClient() {
        Map<String, String> google = query(swaggerAuthorize());

        URI location = webTestClient.get()
                .uri("/oauth2/google/callback?error=access_denied&state=" + google.get("state"))
                .exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();

        assertThat(location.toString()).startsWith(SWAGGER_REDIRECT_URI + "?error=access_denied");
    }

    @Test
    void googleFailureForAGoogleOnlyClientShowsAMessageInsteadOfTheForm() {
        Map<String, String> google = query(swaggerAuthorize());
        GoogleStub.issuesIdToken(backend, google.get("nonce"), GoogleStub.CLIENT_ID, true);
        AuthBackend.federatedSessionRejected(backend, 403, "ACCOUNT_DISABLED");

        callback(google.get("state"), "google-code")
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("This account is disabled.").doesNotContain("name=\"password\""));
    }

    private URI swaggerAuthorize() {
        String uri = UriComponentsBuilder.fromPath("/oauth2/authorize")
                .queryParam("response_type", "code")
                .queryParam("client_id", SWAGGER_CLIENT_ID)
                .queryParam("redirect_uri", SWAGGER_REDIRECT_URI)
                .queryParam("code_challenge", Pkce.challengeOf(VERIFIER))
                .queryParam("code_challenge_method", Pkce.S256)
                .encode().build().toUriString();
        URI location = webTestClient.get().uri(uri).exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();
        assertThat(location.toString()).startsWith(GoogleStub.AUTHORIZATION_URI + "?");
        return location;
    }

    private WebTestClient.ResponseSpec callback(String state, String code) {
        return webTestClient.get().uri("/oauth2/google/callback?state=" + state + "&code=" + code).exchange();
    }

    private String authorizePage() {
        String uri = UriComponentsBuilder.fromPath("/oauth2/authorize")
                .queryParam("response_type", "code")
                .queryParam("client_id", CLIENT_ID)
                .queryParam("redirect_uri", REDIRECT_URI)
                .queryParam("code_challenge", Pkce.challengeOf(VERIFIER))
                .queryParam("code_challenge_method", Pkce.S256)
                .encode().build().toUriString();
        return webTestClient.get().uri(uri).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
    }

    private static String requestId(String page) {
        Matcher matcher = REQUEST_ID.matcher(page);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private Map<String, String> googleRedirect(String requestId) {
        URI location = webTestClient.get().uri("/oauth2/google?request_id=" + requestId)
                .exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();
        assertThat(location.toString()).startsWith(GoogleStub.AUTHORIZATION_URI + "?");
        return query(location);
    }

    private static Map<String, String> query(URI location) {
        return UriComponentsBuilder.fromUri(location).build(true).getQueryParams().toSingleValueMap().entrySet()
                .stream().collect(Collectors.toMap(Map.Entry::getKey,
                        entry -> URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8)));
    }
}
