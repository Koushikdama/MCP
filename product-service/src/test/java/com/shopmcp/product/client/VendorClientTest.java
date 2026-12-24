package com.shopmcp.product.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.product.client.dto.VendorRatingDto;
import com.shopmcp.product.config.ServiceUrls;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.security.GatewayAuthentication;
import com.shopmcp.product.security.GatewayHeaders;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class VendorClientTest {

    private static final String USER_ID = "11111111-1111-4111-8111-111111111111";
    private static final String BY_USER = "/internal/vendors/by-user/" + USER_ID;
    private static final String VENDOR_JSON = """
            {"id":"v-1","userId":"%s","storeName":"Acme Audio","status":"APPROVED","extra":"ignored"}
            """.formatted(USER_ID);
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
        client = new VendorClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl(),
                        server.baseUrl()),
                new DownstreamGuard());
    }

    @Test
    void findsVendorByUserAndForwardsTheCallerId() {
        server.stubFor(get(urlEqualTo(BY_USER)).willReturn(json(200, VENDOR_JSON)));
        CurrentUser caller = new CurrentUser("caller-1", null, null, Set.of(), Set.of());

        StepVerifier.create(client.findByUserId(USER_ID)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new GatewayAuthentication(caller))))
                .assertNext(vendor -> {
                    assertThat(vendor.id()).isEqualTo("v-1");
                    assertThat(vendor.isApproved()).isTrue();
                })
                .verifyComplete();
        server.verify(getRequestedFor(urlEqualTo(BY_USER)).withHeader(GatewayHeaders.USER_ID, equalTo("caller-1")));
    }

    @Test
    void unknownVendorIsEmpty() {
        server.stubFor(get(urlEqualTo(BY_USER)).willReturn(json(404, "{\"code\":\"VENDOR_NOT_FOUND\"}")));

        StepVerifier.create(client.findByUserId(USER_ID)).verifyComplete();
        server.verify(1, getRequestedFor(urlEqualTo(BY_USER)));
    }

    @Test
    void unavailableVendorServiceIsRetriedThenMapped() {
        server.stubFor(get(urlEqualTo(BY_USER)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findByUserId(USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        server.verify(3, getRequestedFor(urlEqualTo(BY_USER)));
    }

    @Test
    void unexpectedClientErrorIsNotRetried() {
        server.stubFor(get(urlEqualTo(BY_USER)).willReturn(aResponse().withStatus(401)));

        StepVerifier.create(client.findByUserId(USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        server.verify(1, getRequestedFor(urlEqualTo(BY_USER)));
    }

    @Test
    void batchSendsDistinctIds() {
        server.stubFor(post(urlEqualTo("/internal/vendors/batch")).willReturn(json(200, "[" + VENDOR_JSON + "]")));

        StepVerifier.create(client.findByIds(List.of("v-1", "v-1")).collectList())
                .assertNext(vendors -> assertThat(vendors).extracting("storeName").containsExactly("Acme Audio"))
                .verifyComplete();
        server.verify(postRequestedFor(urlEqualTo("/internal/vendors/batch"))
                .withRequestBody(equalToJson("{\"vendorIds\":[\"v-1\"]}")));
    }

    @Test
    void emptyBatchMakesNoCall() {
        StepVerifier.create(client.findByIds(List.of())).verifyComplete();
        server.verify(0, postRequestedFor(urlEqualTo("/internal/vendors/batch")));
    }

    @Test
    void ratingIsSentAsAbsoluteValue() {
        server.stubFor(put(urlEqualTo("/internal/vendors/v-1/rating")).willReturn(aResponse().withStatus(204)));

        StepVerifier.create(client.updateRating("v-1", new VendorRatingDto(new BigDecimal("4.7"), 3)))
                .verifyComplete();
        server.verify(putRequestedFor(urlEqualTo("/internal/vendors/v-1/rating"))
                .withRequestBody(equalToJson("{\"average\":4.7,\"count\":3}")));
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }
}
