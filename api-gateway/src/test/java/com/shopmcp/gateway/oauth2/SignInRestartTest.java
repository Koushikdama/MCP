package com.shopmcp.gateway.oauth2;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.gateway.support.AuthTestBase;
import com.shopmcp.gateway.support.GoogleStub;
import java.net.URI;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponentsBuilder;

class SignInRestartTest extends AuthTestBase {

    private static final String VERIFIER = "k3vQ9pR2sT8uV1wX4yZ7aB0cD3eF6gH9iJ2kL5mN8oP1qR4sT7uV0wX3yZ6";
    private static final Pattern REQUEST_ID = Pattern.compile("name=\"request_id\" value=\"([^\"]+)\"");
    private static final Pattern START_AGAIN =
            Pattern.compile("<a class=\"button\" href=\"([^\"]+)\">Start again</a>");
    private static final Duration PAST_REQUEST_TTL = Duration.ofMinutes(11);

    @LocalServerPort
    private int port;

    @Test
    void expiredSignInOffersToStartTheSameRequestAgain() {
        String requestId = find(REQUEST_ID, authorizePage("shopmcp-web", "http://localhost:5173/oauth2/callback"));
        clock.advance(PAST_REQUEST_TTL);

        String page = signIn(requestId);

        assertThat(page).contains("This sign-in request has expired. Start again to sign in.");
        String restart = HtmlUtils.htmlUnescape(find(START_AGAIN, page));
        assertThat(restart).startsWith("/oauth2/authorize?response_type=code&client_id=shopmcp-web")
                .contains("code_challenge=" + Pkce.challengeOf(VERIFIER)).contains("state=app-state");
        String fresh = webTestClient.get().uri(absolute(restart)).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(find(REQUEST_ID, fresh)).isNotEqualTo(requestId);
    }

    @Test
    void expiredGoogleSignInRestartsStraightAtGoogle() {
        URI google = webTestClient.get().uri(authorizeUri("shopmcp-swagger",
                        "http://localhost:8080/swagger-ui/oauth2-redirect.html")).exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();
        String state = UriComponentsBuilder.fromUri(google).build().getQueryParams().getFirst("state");
        clock.advance(PAST_REQUEST_TTL);

        String page = webTestClient.get().uri("/oauth2/google/callback?state=" + state + "&code=google-code")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult().getResponseBody();

        URI restarted = webTestClient.get().uri(absolute(HtmlUtils.htmlUnescape(find(START_AGAIN, page))))
                .exchange()
                .expectStatus().isFound()
                .expectBody().returnResult().getResponseHeaders().getLocation();
        assertThat(restarted.toString()).startsWith(GoogleStub.AUTHORIZATION_URI + "?");
    }

    @Test
    void unknownRequestHasNoRestartLink() {
        String page = signIn("never-issued");

        assertThat(page).contains("Go back to the app and start again.").doesNotContain("Start again</a>");
    }

    @Test
    void cancelledRequestCannotBeRestarted() {
        String requestId = find(REQUEST_ID, authorizePage("shopmcp-web", "http://localhost:5173/oauth2/callback"));
        webTestClient.post().uri("/oauth2/cancel")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("request_id", requestId))
                .exchange()
                .expectStatus().isFound();

        assertThat(signIn(requestId)).doesNotContain("Start again</a>");
    }

    private String signIn(String requestId) {
        return webTestClient.post().uri("/oauth2/authorize")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("request_id", requestId)
                        .with("email", "asha@example.com")
                        .with("password", "Secret#2024"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody(String.class).returnResult().getResponseBody();
    }

    private String authorizePage(String clientId, String redirectUri) {
        return webTestClient.get().uri(authorizeUri(clientId, redirectUri)).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
    }

    private static String authorizeUri(String clientId, String redirectUri) {
        return UriComponentsBuilder.fromPath("/oauth2/authorize")
                .queryParam("response_type", "code")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirectUri)
                .queryParam("code_challenge", Pkce.challengeOf(VERIFIER))
                .queryParam("code_challenge_method", Pkce.S256)
                .queryParam("state", "app-state")
                .encode().build().toUriString();
    }

    private URI absolute(String relative) {
        return URI.create("http://localhost:" + port + relative);
    }

    private static String find(Pattern pattern, String page) {
        Matcher matcher = pattern.matcher(page);
        assertThat(matcher.find()).as("pattern %s in page", pattern).isTrue();
        return matcher.group(1);
    }
}
