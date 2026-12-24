package com.shopmcp.product.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.product.client.dto.CreateInventoryRequestDto;
import com.shopmcp.product.config.DownstreamProperties;
import com.shopmcp.product.config.ServiceUrls;
import com.shopmcp.product.exception.DownstreamTimeoutException;
import com.shopmcp.product.exception.DownstreamUnavailableException;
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

    private static final String INVENTORY = "/internal/inventory";
    private static final String AVAILABILITY = "/internal/inventory/availability";
    private static final CreateInventoryRequestDto REQUEST = new CreateInventoryRequestDto("p-1", "v-1", 50, 5);
    private static WireMockServer server;

    private InventoryClient client;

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
        client = new InventoryClient(new InternalWebClientFactory(WebClient.builder()),
                new ServiceUrls(server.baseUrl(), server.baseUrl(), server.baseUrl(),
                        server.baseUrl()), new DownstreamGuard(),
                new DownstreamProperties(Duration.ofSeconds(1), Duration.ofSeconds(1)));
    }

    @Test
    void createsInventory() {
        server.stubFor(post(urlEqualTo(INVENTORY)).willReturn(json(201, """
                {"productId":"p-1","vendorId":"v-1","availableQuantity":50,"reservedQuantity":0,"lowStockThreshold":5}
                """)));

        StepVerifier.create(client.createInventory(REQUEST))
                .assertNext(inventory -> assertThat(inventory.availableQuantity()).isEqualTo(50))
                .verifyComplete();
        server.verify(postRequestedFor(urlEqualTo(INVENTORY)).withRequestBody(equalToJson(
                "{\"productId\":\"p-1\",\"vendorId\":\"v-1\",\"initialQuantity\":50,\"lowStockThreshold\":5}")));
    }

    @Test
    void existingInventoryCountsAsSuccess() {
        server.stubFor(post(urlEqualTo(INVENTORY)).willReturn(json(409, "{\"code\":\"INVENTORY_ALREADY_EXISTS\"}")));

        StepVerifier.create(client.createInventory(REQUEST))
                .assertNext(inventory -> {
                    assertThat(inventory.productId()).isEqualTo("p-1");
                    assertThat(inventory.reservedQuantity()).isZero();
                })
                .verifyComplete();
    }

    @Test
    void serverErrorBecomesUnavailable() {
        server.stubFor(post(urlEqualTo(INVENTORY)).willReturn(aResponse().withStatus(500)));

        StepVerifier.create(client.createInventory(REQUEST))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        server.verify(1, postRequestedFor(urlEqualTo(INVENTORY)));
    }

    @Test
    void slowInventoryTimesOutAfterRetries() {
        server.stubFor(post(urlEqualTo(INVENTORY)).willReturn(json(201, "{}").withFixedDelay(1_500)));

        StepVerifier.create(client.createInventory(REQUEST))
                .expectError(DownstreamTimeoutException.class)
                .verify(Duration.ofSeconds(20));
        server.verify(3, postRequestedFor(urlEqualTo(INVENTORY)));
    }

    @Test
    void readsAvailability() {
        server.stubFor(post(urlEqualTo(AVAILABILITY)).willReturn(json(200,
                "[{\"productId\":\"p-1\",\"availableQuantity\":48,\"inStock\":true}]")));

        StepVerifier.create(client.findAvailability(List.of("p-1")).collectList())
                .assertNext(availability -> assertThat(availability.getFirst().inStock()).isTrue())
                .verifyComplete();
    }

    @Test
    void unavailableAvailabilityIsRetried() {
        server.stubFor(post(urlEqualTo(AVAILABILITY)).willReturn(aResponse().withStatus(503)));

        StepVerifier.create(client.findAvailability(List.of("p-1")))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        server.verify(3, postRequestedFor(urlEqualTo(AVAILABILITY)));
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody(body);
    }
}
