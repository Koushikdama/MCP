package com.shopmcp.notification.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.notification.config.ServiceUrls;
import com.shopmcp.notification.exception.DownstreamUnavailableException;
import com.shopmcp.notification.exception.UserNotFoundException;
import com.shopmcp.notification.security.CurrentUser;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class UserClientTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String USER_JSON = """
            {"id":"3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22","email":"asha@example.com","firstName":"Asha",
             "lastName":"Rao","phone":"+919876543210","status":"ACTIVE","roles":["USER","VENDOR","SUPPORT_AGENT"]}
            """;
    private static WireMockServer server;

    private UserClient client;

    @BeforeAll
    static void start() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void setUp() {
        server.resetAll();
        client = new UserClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl()), new DownstreamGuard());
    }

    @Test
    void findsUserById() {
        server.stubFor(get(urlEqualTo("/internal/users/" + USER_ID)).willReturn(json(200, USER_JSON)));

        StepVerifier.create(client.findById(USER_ID))
                .assertNext(user -> {
                    assertThat(user.email()).isEqualTo("asha@example.com");
                    assertThat(user.firstName()).isEqualTo("Asha");
                    assertThat(user.status()).isEqualTo("ACTIVE");
                    assertThat(user.roles()).contains("SUPPORT_AGENT");
                })
                .verifyComplete();

        server.verify(getRequestedFor(urlEqualTo("/internal/users/" + USER_ID)));
    }

    @Test
    void forwardsCallerUserId() {
        server.stubFor(get(urlEqualTo("/internal/users/" + USER_ID)).willReturn(json(200, USER_JSON)));
        CurrentUser caller = new CurrentUser("caller-1", "caller@example.com", "Caller", Set.of("USER"), Set.of());

        StepVerifier.create(client.findById(USER_ID)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                                new PreAuthenticatedAuthenticationToken(caller, "", Set.of()))))
                .expectNextCount(1)
                .verifyComplete();

        server.verify(getRequestedFor(urlEqualTo("/internal/users/" + USER_ID))
                .withHeader("X-User-Id", equalTo("caller-1")));
    }

    @Test
    void notFoundMapsToUserNotFoundWithoutRetry() {
        server.stubFor(get(urlEqualTo("/internal/users/" + USER_ID))
                .willReturn(json(404, "{\"code\":\"USER_NOT_FOUND\"}")));

        StepVerifier.create(client.findById(USER_ID))
                .expectError(UserNotFoundException.class)
                .verify();

        server.verify(1, getRequestedFor(urlEqualTo("/internal/users/" + USER_ID)));
    }

    @Test
    void unavailableIsRetriedThenMapped() {
        server.stubFor(get(urlEqualTo("/internal/users/" + USER_ID)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findById(USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        server.verify(3, getRequestedFor(urlEqualTo("/internal/users/" + USER_ID)));
    }

    @Test
    void listsAdmins() {
        server.stubFor(get(urlEqualTo("/internal/users/admins")).willReturn(json(200, "[" + USER_JSON + ","
                + USER_JSON.replace("3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22", "a1b2c3d4-0000-4000-8000-00000000c5d0")
                + "]")));

        StepVerifier.create(client.findAdmins().collectList())
                .assertNext(admins -> assertThat(admins).hasSize(2))
                .verifyComplete();
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }
}
