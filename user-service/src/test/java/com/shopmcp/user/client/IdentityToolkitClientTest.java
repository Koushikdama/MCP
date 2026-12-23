package com.shopmcp.user.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.user.config.FirebaseAuthProperties;
import com.shopmcp.user.exception.AccountDisabledException;
import com.shopmcp.user.exception.AccountLockedException;
import com.shopmcp.user.exception.DownstreamUnavailableException;
import com.shopmcp.user.exception.IdentityProviderException;
import com.shopmcp.user.exception.InvalidCredentialsException;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class IdentityToolkitClientTest {

    private static final String API_KEY = "test-api-key";
    private static final String SIGN_IN_PATH = "/v1/accounts:signInWithPassword";
    private static final WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());

    private IdentityToolkitClient client;

    @BeforeAll
    static void start() {
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void setUp() {
        server.resetAll();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("webClientBuilder", WebClient.builder());
        FirebaseAuthProperties properties = new FirebaseAuthProperties(server.baseUrl(), API_KEY, Duration.ofSeconds(2));
        client = new IdentityToolkitClient(beans.getBeanProvider(WebClient.Builder.class), properties,
                new DownstreamGuard());
    }

    @Test
    void signInMapsSession() {
        server.stubFor(post(urlPathEqualTo(SIGN_IN_PATH))
                .withQueryParam("key", equalTo(API_KEY))
                .willReturn(json(200, """
                        {"localId":"user-1","email":"asha@example.com","idToken":"id-token",
                         "refreshToken":"refresh-token","expiresIn":"3600","registered":true}""")));

        StepVerifier.create(client.signInWithPassword("asha@example.com", "Sunrise@2026"))
                .assertNext(session -> {
                    assertThat(session.uid()).isEqualTo("user-1");
                    assertThat(session.idToken()).isEqualTo("id-token");
                    assertThat(session.refreshToken()).isEqualTo("refresh-token");
                    assertThat(session.expiresInSeconds()).isEqualTo(3600);
                })
                .verifyComplete();
        server.verify(postRequestedFor(urlPathEqualTo(SIGN_IN_PATH)).withRequestBody(equalToJson("""
                {"email":"asha@example.com","password":"Sunrise@2026","returnSecureToken":true}""")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_PASSWORD"})
    void badCredentialsAreUnauthorized(String code) {
        stubSignInError(code);

        StepVerifier.create(client.signInWithPassword("asha@example.com", "wrong"))
                .expectError(InvalidCredentialsException.class)
                .verify();
    }

    @Test
    void disabledAccountIsForbidden() {
        stubSignInError("USER_DISABLED");

        StepVerifier.create(client.signInWithPassword("asha@example.com", "Sunrise@2026"))
                .expectError(AccountDisabledException.class)
                .verify();
    }

    @Test
    void throttlingIsLocked() {
        stubSignInError("TOO_MANY_ATTEMPTS_TRY_LATER : Access to this account has been temporarily disabled.");

        StepVerifier.create(client.signInWithPassword("asha@example.com", "wrong"))
                .expectError(AccountLockedException.class)
                .verify();
    }

    @Test
    void unknownProviderErrorIsInternal() {
        stubSignInError("API_KEY_INVALID");

        StepVerifier.create(client.signInWithPassword("asha@example.com", "Sunrise@2026"))
                .expectError(IdentityProviderException.class)
                .verify();
    }

    @Test
    void providerOutageIsUnavailable() {
        server.stubFor(post(urlPathEqualTo(SIGN_IN_PATH)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.signInWithPassword("asha@example.com", "Sunrise@2026"))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    private static void stubSignInError(String message) {
        server.stubFor(post(urlPathEqualTo(SIGN_IN_PATH)).willReturn(json(400, errorBody(message))));
    }

    private static String errorBody(String message) {
        return """
                {"error":{"code":400,"message":"%s","errors":[{"message":"%s","domain":"global","reason":"invalid"}]}}"""
                .formatted(message, message);
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
    }
}
