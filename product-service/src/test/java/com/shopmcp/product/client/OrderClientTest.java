package com.shopmcp.product.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.shopmcp.product.client.dto.DeliveryDto;
import com.shopmcp.product.config.DownstreamProperties;
import com.shopmcp.product.config.ServiceUrls;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

class OrderClientTest {

    private static final String DELIVERIES = "/internal/orders/deliveries?userId=u-1&productId=p-1";
    private static WireMockServer server;

    private OrderClient client;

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
        client = new OrderClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl(),
                        server.baseUrl()),
                new DownstreamGuard(), new DownstreamProperties(Duration.ofSeconds(5), Duration.ofSeconds(5)));
    }

    @Test
    void readsTheDelivery() {
        server.stubFor(get(urlEqualTo(DELIVERIES)).willReturn(aResponse().withStatus(200)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"delivered\":true,\"deliveredAt\":\"2026-12-20T10:00:00Z\"}")));

        StepVerifier.create(client.findDelivery("u-1", "p-1"))
                .expectNext(new DeliveryDto(true, Instant.parse("2026-12-20T10:00:00Z")))
                .verifyComplete();
    }

    @Test
    void outageIsRetriedThenReported() {
        server.stubFor(get(urlEqualTo(DELIVERIES)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findDelivery("u-1", "p-1"))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        server.verify(3, getRequestedFor(urlEqualTo(DELIVERIES)));
    }
}
