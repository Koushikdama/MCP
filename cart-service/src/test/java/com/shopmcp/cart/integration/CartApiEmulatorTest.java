package com.shopmcp.cart.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.shopmcp.cart.security.GatewayUserHeaders;
import com.shopmcp.cart.util.Ids;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"shopmcp.firebase.project-id=demo-cart-service-api",
        "shopmcp.cart.downstream-timeout=500ms"})
@AutoConfigureWebTestClient
class CartApiEmulatorTest {

    private static final String PRODUCT_PATH = "/internal/products/batch";
    private static final String INVENTORY_PATH = "/internal/inventory/availability";
    private static final String AIRDOPES = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";
    private static final String WATCH = "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31";
    private static final WireMockServer downstream = startDownstream();

    @Autowired
    private WebTestClient webTestClient;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.emulator-host", () -> System.getenv("FIRESTORE_EMULATOR_HOST"));
        registry.add("shopmcp.services.product-service", downstream::baseUrl);
        registry.add("shopmcp.services.inventory-service", downstream::baseUrl);
    }

    @AfterAll
    static void stopDownstream() {
        downstream.stop();
    }

    @BeforeEach
    void stubDownstream() {
        downstream.resetAll();
        downstream.stubFor(post(urlEqualTo(PRODUCT_PATH)).willReturn(json("""
                [{"id":"%s","vendorId":"v1","sku":"SE-BOAT-AD141","name":"boAt Airdopes 141","price":1299.00,
                  "currency":"INR","status":"ACTIVE","purchasable":true,"primaryImageUrl":"https://img/1"},
                 {"id":"%s","vendorId":"v1","sku":"SE-NOISE-CFP2","name":"Noise ColorFit Pulse 2","price":1799.00,
                  "currency":"INR","status":"ACTIVE","purchasable":true,"primaryImageUrl":"https://img/2"}]
                """.formatted(AIRDOPES, WATCH))));
        downstream.stubFor(post(urlEqualTo(INVENTORY_PATH)).willReturn(json("""
                [{"productId":"%s","availableQuantity":48,"inStock":true},
                 {"productId":"%s","availableQuantity":3,"inStock":true}]
                """.formatted(AIRDOPES, WATCH))));
    }

    @Test
    void userACartIsInvisibleAndUntouchableForUserB() {
        String userA = Ids.newId();
        String userB = Ids.newId();
        add(userA, AIRDOPES, 2).expectStatus().isOk();

        as(userB).get().uri("/api/cart").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items").isEmpty()
                .jsonPath("$.updatedAt").doesNotExist();
        as(userB).patch().uri("/api/cart/items/{productId}", AIRDOPES)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"quantity\":1}")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("CART_ITEM_NOT_FOUND");
        as(userB).delete().uri("/api/cart/items/{productId}", AIRDOPES).exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("CART_ITEM_NOT_FOUND");
        as(userB).delete().uri("/api/cart").exchange().expectStatus().isNoContent();

        as(userA).get().uri("/api/cart").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(1)
                .jsonPath("$.items[0].quantity").isEqualTo(2);
    }

    @Test
    void fullCartLifecycle() {
        String userId = Ids.newId();
        add(userId, AIRDOPES, 2).expectStatus().isOk();
        add(userId, AIRDOPES, 3).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items[0].quantity").isEqualTo(5)
                .jsonPath("$.items[0].lineTotal").isEqualTo(6495.00)
                .jsonPath("$.items[0].availableQuantity").isEqualTo(48)
                .jsonPath("$.subtotal").isEqualTo(6495.00);
        add(userId, AIRDOPES, 6).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("MAX_QUANTITY_EXCEEDED");
        add(userId, WATCH, 4).expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.code").isEqualTo("INSUFFICIENT_STOCK")
                .jsonPath("$.unavailableItems[0].requested").isEqualTo(4)
                .jsonPath("$.unavailableItems[0].available").isEqualTo(3);
        add(userId, WATCH, 2).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.itemCount").isEqualTo(2)
                .jsonPath("$.totalQuantity").isEqualTo(7)
                .jsonPath("$.items[1].productId").isEqualTo(WATCH);

        as(userId).patch().uri("/api/cart/items/{productId}", AIRDOPES)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"quantity\":1}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.subtotal").isEqualTo(4897.00);

        webTestClient.get().uri("/internal/carts/{userId}", userId)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(userId)
                .jsonPath("$.items[0].productId").isEqualTo(AIRDOPES)
                .jsonPath("$.items[0].quantity").isEqualTo(1)
                .jsonPath("$.items[0].addedAt").exists()
                .jsonPath("$.items[1].productId").isEqualTo(WATCH);

        as(userId).delete().uri("/api/cart/items/{productId}", WATCH).exchange().expectStatus().isNoContent();
        as(userId).delete().uri("/api/cart/items/{productId}", AIRDOPES).exchange().expectStatus().isNoContent();
        as(userId).get().uri("/api/cart").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items").isEmpty()
                .jsonPath("$.updatedAt").exists();

        webTestClient.delete().uri("/internal/carts/{userId}", userId)
                .exchange()
                .expectStatus().isNoContent();
        webTestClient.delete().uri("/internal/carts/{userId}", userId)
                .exchange()
                .expectStatus().isNoContent();
        webTestClient.get().uri("/internal/carts/{userId}", userId)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.items").isEmpty();
    }

    @Test
    void inventoryDownStillAddsAndReadsWithoutStock() {
        String userId = Ids.newId();
        downstream.stubFor(post(urlEqualTo(INVENTORY_PATH)).willReturn(aResponse().withStatus(503)));

        add(userId, WATCH, 5).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items[0].quantity").isEqualTo(5)
                .jsonPath("$.items[0].availableQuantity").doesNotExist()
                .jsonPath("$.items[0].inStock").doesNotExist()
                .jsonPath("$.items[0].issues").isEmpty()
                .jsonPath("$.subtotal").isEqualTo(8995.00);
    }

    @Test
    void productServiceDownFailsTheRead() {
        String userId = Ids.newId();
        add(userId, AIRDOPES, 1).expectStatus().isOk();
        downstream.stubFor(post(urlEqualTo(PRODUCT_PATH)).willReturn(aResponse().withStatus(503)));

        as(userId).get().uri("/api/cart").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("DOWNSTREAM_UNAVAILABLE");
    }

    private WebTestClient.ResponseSpec add(String userId, String productId, int quantity) {
        return as(userId).post().uri("/api/cart/items")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}")
                .exchange();
    }

    private WebTestClient as(String userId) {
        return GatewayUserHeaders.asUser(webTestClient, userId);
    }

    private static ResponseDefinitionBuilder json(String body) {
        return aResponse().withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).withBody(body);
    }

    private static WireMockServer startDownstream() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }
}
