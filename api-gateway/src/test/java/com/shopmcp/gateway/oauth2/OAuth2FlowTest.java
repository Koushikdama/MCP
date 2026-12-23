package com.shopmcp.gateway.oauth2;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.gateway.support.AuthBackend;
import com.shopmcp.gateway.support.AuthTestBase;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.util.UriComponentsBuilder;

class OAuth2FlowTest extends AuthTestBase {

    private static final String CLIENT_ID = "shopmcp-web";
    private static final String REDIRECT_URI = "http://localhost:5173/oauth2/callback";
    private static final String VERIFIER = "k3vQ9pR2sT8uV1wX4yZ7aB0cD3eF6gH9iJ2kL5mN8oP1qR4sT7uV0wX3yZ6";
    private static final String STATE = "xyz-123";
    private static final Pattern REQUEST_ID = Pattern.compile("name=\"request_id\" value=\"([^\"]+)\"");

    @Test
    void authorizationCodeFlowWithPkceIssuesFirebaseTokensOnce() {
        String requestId = startAuthorization();
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionEstablished(backend, false);

        URI callback = submit("/oauth2/authorize", form(requestId, "email", "asha@example.com",
                "password", "Secret#2024"))
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();
        Map<String, String> query = query(callback);
        assertThat(callback.toString()).startsWith(REDIRECT_URI + "?");
        assertThat(query).containsEntry("state", STATE).containsKey("code");

        token(Map.of("grant_type", "authorization_code", "code", query.get("code"), "redirect_uri", REDIRECT_URI,
                "client_id", CLIENT_ID, "code_verifier", VERIFIER))
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store")
                .expectBody()
                .jsonPath("$.access_token").isEqualTo("id-token-1")
                .jsonPath("$.token_type").isEqualTo("Bearer")
                .jsonPath("$.expires_in").isEqualTo(3600)
                .jsonPath("$.refresh_token").isEqualTo("refresh-1");

        token(Map.of("grant_type", "authorization_code", "code", query.get("code"), "redirect_uri", REDIRECT_URI,
                "client_id", CLIENT_ID, "code_verifier", VERIFIER))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error").isEqualTo("invalid_grant");
    }

    @Test
    void wrongVerifierIsRejected() {
        String code = authorizedCode();

        token(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", REDIRECT_URI,
                "client_id", CLIENT_ID, "code_verifier", VERIFIER.replace('k', 'q')))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.error").isEqualTo("invalid_grant")
                .jsonPath("$.error_description").isEqualTo("The code_verifier does not match the code_challenge.");
    }

    @Test
    void codeIsBoundToItsClient() {
        String code = authorizedCode();

        token(Map.of("grant_type", "authorization_code", "code", code, "client_id", "shopmcp-mobile",
                "redirect_uri", REDIRECT_URI, "code_verifier", VERIFIER))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error").isEqualTo("invalid_grant");
    }

    @Test
    void tokenRequestMustRepeatTheRedirectUri() {
        String code = authorizedCode();

        token(Map.of("grant_type", "authorization_code", "code", code, "client_id", CLIENT_ID,
                "code_verifier", VERIFIER))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error").isEqualTo("invalid_request");
    }

    @Test
    void tokenRequestWithAnotherRedirectUriIsRejected() {
        String code = authorizedCode();

        token(Map.of("grant_type", "authorization_code", "code", code, "client_id", CLIENT_ID,
                "redirect_uri", "http://localhost:3000/oauth2/callback", "code_verifier", VERIFIER))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error").isEqualTo("invalid_grant");
    }

    @Test
    void firebaseOutageShowsTheUnavailablePage() {
        String requestId = startAuthorization();
        backend.stubFor(post(urlPathEqualTo(AuthBackend.SIGN_IN_PATH)).willReturn(aResponse().withStatus(503)));

        submit("/oauth2/authorize", form(requestId, "email", "asha@example.com", "password", "Secret#2024"))
                .expectStatus().isEqualTo(503)
                .expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
                .expectBody(String.class).value(body -> assertThat(body).contains("temporarily unavailable"));
    }

    @Test
    void unknownClientGetsAnErrorPageAndNoRedirect() {
        webTestClient.get().uri(authorizeUri("unknown-app", REDIRECT_URI, Pkce.challengeOf(VERIFIER), Pkce.S256))
                .exchange()
                .expectStatus().isBadRequest()
                .expectHeader().doesNotExist(HttpHeaders.LOCATION)
                .expectBody(String.class).value(body -> assertThat(body).contains("not registered"));
    }

    @Test
    void unregisteredRedirectUriIsNeverUsed() {
        webTestClient.get().uri(authorizeUri(CLIENT_ID, "https://evil.example/cb", Pkce.challengeOf(VERIFIER),
                        Pkce.S256))
                .exchange()
                .expectStatus().isBadRequest()
                .expectHeader().doesNotExist(HttpHeaders.LOCATION);
    }

    @Test
    void plainChallengeMethodIsRejectedViaRedirect() {
        URI location = webTestClient.get().uri(authorizeUri(CLIENT_ID, REDIRECT_URI, Pkce.challengeOf(VERIFIER),
                        "plain"))
                .exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();

        assertThat(query(location)).containsEntry("error", "invalid_request").containsEntry("state", STATE);
    }

    @Test
    void missingChallengeIsRejectedViaRedirect() {
        URI location = webTestClient.get().uri(authorizeUri(CLIENT_ID, REDIRECT_URI, null, null))
                .exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();

        assertThat(query(location)).containsEntry("error", "invalid_request");
    }

    @Test
    void signinPageIsHardenedAndEscapesInput() {
        String requestId = startAuthorization();
        AuthBackend.firebaseRejects(backend, "INVALID_LOGIN_CREDENTIALS");

        submit("/oauth2/authorize", form(requestId, "email", "\"><script>alert(1)</script>", "password", "x"))
                .expectStatus().isBadRequest()
                .expectHeader().valueEquals("Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'")
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL, "no-store")
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("The email or password is incorrect.")
                        .contains("&quot;&gt;&lt;script&gt;")
                        .doesNotContain("<script>alert(1)</script>"));
    }

    @Test
    void browserSigninFromThePageItselfIsAccepted() {
        URI page = webTestClient.get().uri(authorizeUri(CLIENT_ID, REDIRECT_URI, Pkce.challengeOf(VERIFIER),
                        Pkce.S256))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Referrer-Policy", "same-origin")
                .expectBody(String.class).value(body -> assertThat(body)
                        .contains("<meta name=\"referrer\" content=\"same-origin\">"))
                .returnResult().getUrl();
        String requestId = startAuthorization();
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionEstablished(backend, false);

        webTestClient.post().uri("/oauth2/authorize")
                .header(HttpHeaders.ORIGIN, page.getScheme() + "://" + page.getAuthority())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form(requestId, "email", "asha@example.com",
                        "password", "Secret#2024")))
                .exchange()
                .expectStatus().isFound();
    }

    @Test
    void failedSigninKeepsTheRequestUsable() {
        String requestId = startAuthorization();
        AuthBackend.firebaseRejects(backend, "INVALID_LOGIN_CREDENTIALS");
        submit("/oauth2/authorize", form(requestId, "email", "asha@example.com", "password", "wrong"))
                .expectStatus().isBadRequest();

        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionEstablished(backend, false);
        submit("/oauth2/authorize", form(requestId, "email", "asha@example.com", "password", "Secret#2024"))
                .expectStatus().isFound();
    }

    @Test
    void cancelRedirectsWithAccessDenied() {
        String requestId = startAuthorization();

        URI location = submit("/oauth2/cancel", form(requestId))
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();

        assertThat(query(location)).containsEntry("error", "access_denied").containsEntry("state", STATE);
    }

    @Test
    void unknownRequestIdShowsTheExpiredPage() {
        submit("/oauth2/authorize", form("no-such-request", "email", "a@b.co", "password", "x"))
                .expectStatus().isBadRequest()
                .expectBody(String.class).value(body -> assertThat(body).contains("expired"));
    }

    @Test
    void refreshGrantReturnsNewTokens() {
        AuthBackend.firebaseRefreshes(backend, "id-token-5");
        AuthBackend.sessionEstablished(backend, false);

        token(Map.of("grant_type", "refresh_token", "refresh_token", "refresh-1", "client_id", CLIENT_ID))
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.access_token").isEqualTo("id-token-5")
                .jsonPath("$.refresh_token").isEqualTo("refresh-2");
    }

    @Test
    void tokenEndpointErrorsFollowRfc6749() {
        token(Map.of("grant_type", "password", "client_id", CLIENT_ID))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.error").isEqualTo("unsupported_grant_type");
        token(Map.of("grant_type", "authorization_code", "client_id", "nobody", "code", "c",
                "code_verifier", VERIFIER))
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.error").isEqualTo("invalid_client");
    }

    @Test
    void metadataAdvertisesPkceS256Only() {
        webTestClient.get().uri("/.well-known/oauth-authorization-server")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.issuer").isEqualTo("http://localhost:8080")
                .jsonPath("$.token_endpoint").isEqualTo("http://localhost:8080/oauth2/token")
                .jsonPath("$.code_challenge_methods_supported[0]").isEqualTo("S256")
                .jsonPath("$.code_challenge_methods_supported.length()").isEqualTo(1)
                .jsonPath("$.token_endpoint_auth_methods_supported[0]").isEqualTo("none");
    }

    private String authorizedCode() {
        String requestId = startAuthorization();
        AuthBackend.firebaseAccepts(backend, "id-token-1");
        AuthBackend.sessionEstablished(backend, false);
        URI callback = submit("/oauth2/authorize", form(requestId, "email", "asha@example.com",
                "password", "Secret#2024"))
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();
        return query(callback).get("code");
    }

    private String startAuthorization() {
        String page = webTestClient.get().uri(authorizeUri(CLIENT_ID, REDIRECT_URI, Pkce.challengeOf(VERIFIER),
                        Pkce.S256))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
                .expectBody(String.class).returnResult().getResponseBody();
        Matcher matcher = REQUEST_ID.matcher(page);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private static String authorizeUri(String clientId, String redirectUri, String challenge, String method) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath("/oauth2/authorize")
                .queryParam("response_type", "code")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("state", STATE);
        if (challenge != null) {
            builder.queryParam("code_challenge", challenge).queryParam("code_challenge_method", method);
        }
        return builder.encode().build().toUriString();
    }

    private WebTestClient.ResponseSpec submit(String path, MultiValueMap<String, String> form) {
        return webTestClient.post().uri(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .exchange();
    }

    private WebTestClient.ResponseSpec token(Map<String, String> parameters) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        parameters.forEach(form::add);
        return submit("/oauth2/token", form);
    }

    private static MultiValueMap<String, String> form(String requestId, String... pairs) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("request_id", requestId);
        for (int index = 0; index < pairs.length; index += 2) {
            form.add(pairs[index], pairs[index + 1]);
        }
        return form;
    }

    private static Map<String, String> query(URI location) {
        return UriComponentsBuilder.fromUri(location).build().getQueryParams().toSingleValueMap().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        entry -> URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8)));
    }
}
