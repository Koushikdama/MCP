package com.shopmcp.cart.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.config.CartProperties;
import com.shopmcp.cart.config.ServiceUrls;
import com.shopmcp.cart.exception.DownstreamTimeoutException;
import com.shopmcp.cart.exception.DownstreamUnavailableException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class InventoryClientTest {

    private static final String FIRST = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";
    private static final String SECOND = "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31";
    private static final String PATH = "/internal/inventory/availability";
    private static final Duration TIMEOUT = Duration.ofMillis(300);
    private static final WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());

    private InventoryClient client;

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
        client = new InventoryClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl()), new DownstreamGuard(),
                new CartProperties(50, 10, TIMEOUT));
    }

    @Test
    void readsAvailability() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(json("""
                [{"productId":"%s","availableQuantity":48,"inStock":true},
                 {"productId":"%s","availableQuantity":0,"inStock":false}]
                """.formatted(FIRST, SECOND))));

        StepVerifier.create(client.availability(List.of(FIRST, SECOND)).collectList())
                .assertNext(availability -> assertThat(availability).containsExactly(
                        new AvailabilityDto(FIRST, 48, true), new AvailabilityDto(SECOND, 0, false)))
                .verifyComplete();

        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(equalToJson("{\"productIds\":[\"" + FIRST + "\",\"" + SECOND + "\"]}")));
    }

    @Test
    void connectionResetIsUnavailable() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        StepVerifier.create(client.availability(List.of(FIRST)))
                .expectError(DownstreamUnavailableException.class)
                .verify(Duration.ofSeconds(10));
    }

    @Test
    void unexpectedClientErrorIsUnavailable() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(401)));

        StepVerifier.create(client.availability(List.of(FIRST)))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        server.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void slowResponseIsATimeout() {
        server.stubFor(post(urlEqualTo(PATH)).willReturn(json("[]").withFixedDelay(1_000)));

        StepVerifier.create(client.availability(List.of(FIRST)))
                .expectError(DownstreamTimeoutException.class)
                .verify(Duration.ofSeconds(10));
    }

    private static ResponseDefinitionBuilder json(String body) {
        return aResponse().withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).withBody(body);
    }
}
