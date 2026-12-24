package com.shopmcp.inventory.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.shopmcp.inventory.client.dto.VendorSummaryDto;
import com.shopmcp.inventory.config.ServiceUrls;
import com.shopmcp.inventory.exception.DownstreamUnavailableException;
import com.shopmcp.inventory.security.CurrentUser;
import com.shopmcp.inventory.security.GatewayAuthentication;
import com.shopmcp.inventory.security.InternalHeaders;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class VendorClientTest {

    private static final String PATH = "/internal/vendors/by-user/" + USER_ID;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static WireMockServer server;

    private VendorClient client;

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
        client = new VendorClient(new InternalWebClientFactory(WebClient.builder()), new DownstreamGuard(),
                new ServiceUrls(server.baseUrl(), server.baseUrl(),
                        server.baseUrl()));
    }

    @Test
    void returnsTheVendorAndForwardsTheGatewayUser() {
        stubVendor();
        CurrentUser user = new CurrentUser(USER_ID, null, null, Set.of("USER", "VENDOR"), Set.of());

        StepVerifier.create(client.findByUserId(USER_ID)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new GatewayAuthentication(user))))
                .expectNext(new VendorSummaryDto(VENDOR_ID, USER_ID, "Sharma Electronics", "APPROVED"))
                .expectComplete()
                .verify(TIMEOUT);

        server.verify(getRequestedFor(urlEqualTo(PATH)).withHeader(InternalHeaders.USER_ID, equalTo(USER_ID)));
    }

    @Test
    void anonymousCallerSendsNoUserHeader() {
        stubVendor();
        AnonymousAuthenticationToken anonymous = new AnonymousAuthenticationToken("key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

        StepVerifier.create(client.findByUserId(USER_ID)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(anonymous)))
                .expectNextCount(1)
                .expectComplete()
                .verify(TIMEOUT);

        server.verify(getRequestedFor(urlEqualTo(PATH)).withoutHeader(InternalHeaders.USER_ID));
    }

    @Test
    void missingVendorIsEmpty() {
        server.stubFor(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(404)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .withBody("{\"code\":\"VENDOR_NOT_FOUND\"}")));

        StepVerifier.create(client.findByUserId(USER_ID)).expectComplete().verify(TIMEOUT);
    }

    private static void stubVendor() {
        server.stubFor(get(urlEqualTo(PATH)).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"id\":\"" + VENDOR_ID + "\",\"userId\":\"" + USER_ID
                        + "\",\"storeName\":\"Sharma Electronics\",\"status\":\"APPROVED\",\"extra\":1}")));
    }

    @Test
    void unavailableVendorServiceIsRetriedThenReported() {
        server.stubFor(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findByUserId(USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify(TIMEOUT);

        server.verify(3, getRequestedFor(urlEqualTo(PATH)));
    }
}
