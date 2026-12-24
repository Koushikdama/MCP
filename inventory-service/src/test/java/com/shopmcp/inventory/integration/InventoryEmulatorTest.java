package com.shopmcp.inventory.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.shopmcp.inventory.config.InventoryProperties;
import com.shopmcp.inventory.dto.request.CreateReservationRequest;
import com.shopmcp.inventory.dto.request.StockItemRequest;
import com.shopmcp.inventory.dto.request.StockReturnRequest;
import com.shopmcp.inventory.dto.response.ReservationDto;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.exception.InsufficientStockException;
import com.shopmcp.inventory.exception.ValidationException;
import com.shopmcp.inventory.repository.InventoryItemRepository;
import com.shopmcp.inventory.scheduler.ReservationExpiryJob;
import com.shopmcp.inventory.service.ReservationService;
import com.shopmcp.inventory.service.StockReturnService;
import com.shopmcp.inventory.support.GatewayUser;
import com.shopmcp.inventory.util.Ids;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@SpringBootTest(properties = "shopmcp.inventory.expiry.initial-delay=1h")
@AutoConfigureWebTestClient
@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class InventoryEmulatorTest {

    private static final String NOTIFICATIONS = "/internal/notifications";
    private static final String BACK_IN_STOCK = "/internal/products/.*/back-in-stock";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final WireMockServer remote = startRemote();

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private StockReturnService stockReturnService;

    @Autowired
    private InventoryItemRepository inventoryItems;

    @Autowired
    private InventoryProperties properties;

    private String vendorUserA;
    private String vendorA;
    private String vendorUserB;
    private String vendorB;

    @DynamicPropertySource
    static void firestore(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.emulator-host", () -> System.getenv("FIRESTORE_EMULATOR_HOST"));
        registry.add("shopmcp.firebase.project-id", () -> "demo-inventory-service-test");
        registry.add("shopmcp.services.vendor-service", remote::baseUrl);
        registry.add("shopmcp.services.notification-service", remote::baseUrl);
        registry.add("shopmcp.services.product-service", remote::baseUrl);
    }

    @AfterAll
    static void stopRemote() {
        remote.stop();
    }

    @BeforeEach
    void stubVendors() {
        vendorUserA = Ids.newId();
        vendorA = Ids.newId();
        vendorUserB = Ids.newId();
        vendorB = Ids.newId();
        remote.stubFor(vendor(vendorUserA, vendorA));
        remote.stubFor(vendor(vendorUserB, vendorB));
        remote.stubFor(post(urlEqualTo(NOTIFICATIONS)).willReturn(aResponse().withStatus(HttpStatus.ACCEPTED.value())
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"accepted\":1}")));
        remote.stubFor(post(urlPathMatching(BACK_IN_STOCK)).willReturn(aResponse()
                .withStatus(HttpStatus.ACCEPTED.value())));
    }

    @Test
    void createIsUniquePerProductAndFeedsAvailability() {
        String productId = createInventory(vendorA, 7, 2);
        String unknown = Ids.newId();

        internalPost("/internal/inventory", Map.of("productId", productId, "vendorId", vendorA,
                "initialQuantity", 7))
                .expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("INVENTORY_ALREADY_EXISTS");

        internalPost("/internal/inventory/availability",
                Map.of("productIds", List.of(productId, unknown, productId)))
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].productId").isEqualTo(productId)
                .jsonPath("$[0].availableQuantity").isEqualTo(7)
                .jsonPath("$[0].inStock").isEqualTo(true);
    }

    @Test
    void concurrentReservationsForTheLastUnitLetExactlyOneSucceed() {
        String productId = createInventory(vendorA, 1, 0);

        Flux<Boolean> attempts = Flux.just(Ids.newId(), Ids.newId())
                .flatMap(orderId -> reservationService.reserve(reservation(orderId, productId, 1), null)
                        .map(result -> true)
                        .onErrorResume(InsufficientStockException.class, error -> Mono.just(false)));

        StepVerifier.create(attempts.collectList())
                .assertNext(results -> assertThat(results).containsExactlyInAnyOrder(true, false))
                .expectComplete()
                .verify(TIMEOUT);
        assertStock(productId, 0, 1);
    }

    @Test
    void reservationWithOneShortLineReservesNothing() {
        String plenty = createInventory(vendorA, 5, 0);
        String scarce = createInventory(vendorA, 1, 0);

        internalPost("/internal/inventory/reservations", Map.of("orderId", Ids.newId(),
                "items", List.of(line(plenty, 2), line(scarce, 3))))
                .expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.code").isEqualTo("INSUFFICIENT_STOCK")
                .jsonPath("$.unavailableItems.length()").isEqualTo(1)
                .jsonPath("$.unavailableItems[0].productId").isEqualTo(scarce)
                .jsonPath("$.unavailableItems[0].requested").isEqualTo(3)
                .jsonPath("$.unavailableItems[0].available").isEqualTo(1);

        assertStock(plenty, 5, 0);
        assertStock(scarce, 1, 0);
    }

    @Test
    void reserveIsIdempotentByOrderId() {
        String productId = createInventory(vendorA, 10, 0);
        String orderId = Ids.newId();
        Map<String, Object> body = Map.of("orderId", orderId, "items", List.of(line(productId, 2)));

        ReservationDto first = internalPost("/internal/inventory/reservations", body)
                .expectStatus().isCreated()
                .expectBody(ReservationDto.class).returnResult().getResponseBody();
        ReservationDto replay = internalPost("/internal/inventory/reservations", body)
                .expectStatus().isOk()
                .expectBody(ReservationDto.class).returnResult().getResponseBody();

        assertThat(replay).isEqualTo(first);
        assertThat(first.status()).isEqualTo(ReservationStatus.RESERVED);
        assertStock(productId, 8, 2);
    }

    @Test
    void commitIsIdempotentAndCommittedReservationCannotBeReleased() {
        String productId = createInventory(vendorA, 10, 0);
        String reservationId = reserve(productId, 3);

        commit(reservationId).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("COMMITTED");
        commit(reservationId).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("COMMITTED");
        release(reservationId).expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_ACTIVE");

        assertStock(productId, 7, 0);
    }

    @Test
    void releaseIsIdempotentAndReleasedReservationCannotBeCommitted() {
        String productId = createInventory(vendorA, 10, 0);
        String reservationId = reserve(productId, 4);

        release(reservationId).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("RELEASED");
        release(reservationId).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("RELEASED");
        commit(reservationId).expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_ACTIVE");
        commit(Ids.newId()).expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_FOUND");

        assertStock(productId, 10, 0);
    }

    @Test
    void returnsAreIdempotentPerOrderAndProduct() {
        String first = createInventory(vendorA, 10, 0);
        String second = createInventory(vendorA, 10, 0);
        String orderId = Ids.newId();
        String reservationId = internalPost("/internal/inventory/reservations", Map.of("orderId", orderId,
                "items", List.of(line(first, 2), line(second, 1))))
                .expectStatus().isCreated()
                .expectBody(ReservationDto.class).returnResult().getResponseBody().reservationId();

        returns(orderId, List.of(line(first, 2))).expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_ACTIVE");
        commit(reservationId).expectStatus().isOk();

        returns(orderId, List.of(line(first, 3))).expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("items[0]");
        returns(orderId, List.of(line(first, 2))).expectStatus().isOk()
                .expectBody().jsonPath("$.returnedItems").isEqualTo(1);
        returns(orderId, List.of(line(first, 2), line(second, 1))).expectStatus().isOk()
                .expectBody().jsonPath("$.orderId").isEqualTo(orderId).jsonPath("$.returnedItems").isEqualTo(2);
        returns(orderId, List.of(line(first, 2), line(second, 1))).expectStatus().isOk()
                .expectBody().jsonPath("$.returnedItems").isEqualTo(2);
        returns(Ids.newId(), List.of(line(first, 1))).expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_FOUND");

        assertStock(first, 10, 0);
        assertStock(second, 10, 0);
    }

    @Test
    void partialReturnsAreTrackedPerReturnAndNeverExceedTheReservedQuantity() {
        String productId = createInventory(vendorA, 3, 0);
        String orderId = committedOrder(productId, 3);
        String firstReturn = Ids.newId();

        partialReturn(orderId, firstReturn, productId, 1).expectStatus().isOk();
        partialReturn(orderId, firstReturn, productId, 1).expectStatus().isOk()
                .expectBody().jsonPath("$.returnedItems").isEqualTo(1);
        assertStock(productId, 1, 0);
        partialReturn(orderId, Ids.newId(), productId, 3).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("items[0]");
        partialReturn(orderId, Ids.newId(), productId, 2).expectStatus().isOk();
        assertStock(productId, 3, 0);
        partialReturn(orderId, Ids.newId(), productId, 1).expectStatus().isBadRequest();
        returns(orderId, List.of(line(productId, 1))).expectStatus().isBadRequest();
        partialReturn(orderId, "nope", productId, 1).expectStatus().isBadRequest();

        assertStock(productId, 3, 0);
        awaitBackInStock(productId, 1);
    }

    @Test
    void concurrentPartialReturnsCannotReturnMoreThanWasBought() {
        String productId = createInventory(vendorA, 5, 0);
        String orderId = committedOrder(productId, 2);

        StepVerifier.create(Flux.range(0, 4)
                        .flatMap(attempt -> stockReturnService.returnStock(new StockReturnRequest(orderId,
                                        List.of(new StockItemRequest(productId, 1)), Ids.newId()), null)
                                .map(response -> true)
                                .onErrorResume(ValidationException.class, error -> Mono.just(false)))
                        .filter(Boolean::booleanValue)
                        .count())
                .expectNext(2L)
                .expectComplete()
                .verify(TIMEOUT);
        assertStock(productId, 5, 0);
    }

    @Test
    void onlyStockComingBackFromZeroIsAnnounced() {
        String released = createInventory(vendorA, 2, 0);
        release(reserve(released, 2)).expectStatus().isOk();
        awaitBackInStock(released, 1);

        String restocked = createInventory(vendorA, 0, 0);
        asStoreOwner(vendorUserA).post().uri("/api/inventory/{productId}/restock", restocked)
                .bodyValue(Map.of("quantity", 5)).exchange().expectStatus().isOk();
        awaitBackInStock(restocked, 1);
        asStoreOwner(vendorUserA).post().uri("/api/inventory/{productId}/restock", restocked)
                .bodyValue(Map.of("quantity", 5)).exchange().expectStatus().isOk();
        release(reserve(restocked, 3)).expectStatus().isOk();
        asStoreOwner(vendorUserA).put().uri("/api/inventory/{productId}/adjust", restocked)
                .bodyValue(Map.of("availableQuantity", 0, "reason", "Lost stock")).exchange()
                .expectStatus().isOk();
        asStoreOwner(vendorUserA).put().uri("/api/inventory/{productId}/adjust", restocked)
                .bodyValue(Map.of("availableQuantity", 2, "reason", "Found stock")).exchange()
                .expectStatus().isOk();
        awaitBackInStock(restocked, 2);
    }

    @Test
    void restockSucceedsWhenTheAnnouncementFails() {
        String productId = createInventory(vendorA, 0, 0);
        remote.stubFor(post(urlEqualTo("/internal/products/" + productId + "/back-in-stock"))
                .willReturn(aResponse().withStatus(HttpStatus.INTERNAL_SERVER_ERROR.value())));

        asStoreOwner(vendorUserA).post().uri("/api/inventory/{productId}/restock", productId)
                .bodyValue(Map.of("quantity", 5)).exchange().expectStatus().isOk();
        assertStock(productId, 5, 0);
    }

    @Test
    void expiryJobReleasesAbandonedReservations() {
        String productId = createInventory(vendorA, 2, 0);
        String orderId = Ids.newId();
        String reservationId = internalPost("/internal/inventory/reservations", Map.of("orderId", orderId,
                "items", List.of(line(productId, 2)), "ttlMinutes", 1))
                .expectStatus().isCreated()
                .expectBody(ReservationDto.class).returnResult().getResponseBody().reservationId();
        assertStock(productId, 0, 2);

        ReservationExpiryJob job = new ReservationExpiryJob(reservationService, properties,
                Clock.offset(Clock.systemUTC(), Duration.ofHours(1)));
        StepVerifier.create(job.releaseExpired()).expectComplete().verify(TIMEOUT);

        assertStock(productId, 2, 0);
        release(reservationId).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("EXPIRED");
        commit(reservationId).expectStatus().isEqualTo(HttpStatus.CONFLICT);
        StepVerifier.create(job.releaseExpired()).expectComplete().verify(TIMEOUT);
        assertStock(productId, 2, 0);
        awaitBackInStock(productId, 1);
    }

    @Test
    void storeOwnerCannotSeeAnotherStoresInventoryButStaffCan() {
        String productId = createInventory(vendorA, 12, 3);

        asStoreOwner(vendorUserB).get().uri("/api/inventory/{productId}", productId).exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("INVENTORY_NOT_FOUND");
        asStoreOwner(vendorUserB).get().uri("/api/inventory/{productId}/movements", productId).exchange()
                .expectStatus().isNotFound();
        asStoreOwner(vendorUserB).post().uri("/api/inventory/{productId}/restock", productId)
                .bodyValue(Map.of("quantity", 5)).exchange()
                .expectStatus().isNotFound();

        asStoreOwner(vendorUserA).get().uri("/api/inventory/{productId}", productId).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.vendorId").isEqualTo(vendorA)
                .jsonPath("$.availableQuantity").isEqualTo(12)
                .jsonPath("$.lowStock").isEqualTo(false);
        asStoreOwner(vendorUserA).get().uri("/api/inventory?sort=availableQuantity,asc").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].productId").isEqualTo(productId);
        asStoreOwner(vendorUserB).get().uri("/api/inventory?vendorId={vendorId}", vendorA).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
        asStoreOwner(vendorUserB).patch().uri("/api/inventory/{productId}/threshold", productId)
                .bodyValue(Map.of("lowStockThreshold", 1)).exchange()
                .expectStatus().isNotFound();

        asInventoryReader().get().uri("/api/inventory/{productId}", productId).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.vendorId").isEqualTo(vendorA);
        asInventoryReader().get().uri("/api/inventory/{productId}/movements", productId).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(1);
        asInventoryReader().get().uri("/api/inventory?vendorId={vendorId}", vendorA).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].productId").isEqualTo(productId);
        asInventoryReader().post().uri("/api/inventory/{productId}/restock", productId)
                .bodyValue(Map.of("quantity", 5)).exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void ownerStockChangesAreAuditedAndNotifyLowStockOncePerDip() {
        String productId = createInventory(vendorA, 8, 5);

        asStoreOwner(vendorUserA).put().uri("/api/inventory/{productId}/adjust", productId)
                .bodyValue(Map.of("availableQuantity", 4, "reason", "Two units damaged")).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.lowStock").isEqualTo(true).jsonPath("$.availableQuantity").isEqualTo(4);
        asStoreOwner(vendorUserA).put().uri("/api/inventory/{productId}/adjust", productId)
                .bodyValue(Map.of("availableQuantity", 4, "reason", "Recount")).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_STOCK_ADJUSTMENT");
        asStoreOwner(vendorUserA).put().uri("/api/inventory/{productId}/adjust", productId)
                .bodyValue(Map.of("availableQuantity", 3, "reason", "One more damaged")).exchange()
                .expectStatus().isOk();
        awaitLowStockNotifications(productId, 1);

        asStoreOwner(vendorUserA).post().uri("/api/inventory/{productId}/restock", productId)
                .bodyValue(Map.of("quantity", 10, "note", "Diwali stock")).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.availableQuantity").isEqualTo(13).jsonPath("$.lowStock").isEqualTo(false);
        asStoreOwner(vendorUserA).patch().uri("/api/inventory/{productId}/threshold", productId)
                .bodyValue(Map.of("lowStockThreshold", 20)).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.lowStockThreshold").isEqualTo(20).jsonPath("$.lowStock").isEqualTo(true);
        awaitLowStockNotifications(productId, 2);

        asStoreOwner(vendorUserA).get()
                .uri("/api/inventory/{productId}/movements?type=ADJUSTMENT", productId).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(2)
                .jsonPath("$.content[0].quantityDelta").isEqualTo(-1)
                .jsonPath("$.content[0].note").isEqualTo("One more damaged")
                .jsonPath("$.content[0].performedBy").isEqualTo(vendorUserA);
        asInventoryReader().get().uri("/api/inventory/{productId}/movements", productId).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(4)
                .jsonPath("$.content[3].type").isEqualTo("INITIAL");
        asInventoryReader().get().uri("/api/inventory?lowStockOnly=true&vendorId={vendorId}", vendorA).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].productId").isEqualTo(productId);
    }

    private String committedOrder(String productId, int quantity) {
        String orderId = Ids.newId();
        String reservationId = internalPost("/internal/inventory/reservations", Map.of("orderId", orderId,
                "items", List.of(line(productId, quantity))))
                .expectStatus().isCreated()
                .expectBody(ReservationDto.class).returnResult().getResponseBody().reservationId();
        commit(reservationId).expectStatus().isOk();
        return orderId;
    }

    private WebTestClient.ResponseSpec partialReturn(String orderId, String returnId, String productId,
                                                     int quantity) {
        return internalPost("/internal/inventory/returns", Map.of("orderId", orderId, "returnId", returnId,
                "items", List.of(line(productId, quantity))));
    }

    private void awaitBackInStock(String productId, int expected) {
        await().atMost(TIMEOUT).untilAsserted(() -> remote.verify(expected,
                postRequestedFor(urlEqualTo("/internal/products/" + productId + "/back-in-stock"))));
    }

    private void awaitLowStockNotifications(String productId, int expected) {
        await().atMost(TIMEOUT).untilAsserted(() -> remote.verify(expected, postRequestedFor(urlEqualTo(NOTIFICATIONS))
                .withRequestBody(matchingJsonPath("$.referenceId", equalTo(productId)))
                .withRequestBody(matchingJsonPath("$.type", equalTo("LOW_STOCK")))
                .withRequestBody(matchingJsonPath("$.recipientId", equalTo(vendorA)))));
    }

    private String createInventory(String vendorId, int quantity, int threshold) {
        String productId = Ids.newId();
        internalPost("/internal/inventory", Map.of("productId", productId, "vendorId", vendorId,
                "initialQuantity", quantity, "lowStockThreshold", threshold))
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.productId").isEqualTo(productId)
                .jsonPath("$.availableQuantity").isEqualTo(quantity)
                .jsonPath("$.reservedQuantity").isEqualTo(0);
        return productId;
    }

    private String reserve(String productId, int quantity) {
        return internalPost("/internal/inventory/reservations", Map.of("orderId", Ids.newId(),
                "items", List.of(line(productId, quantity))))
                .expectStatus().isCreated()
                .expectBody(ReservationDto.class).returnResult().getResponseBody().reservationId();
    }

    private WebTestClient.ResponseSpec commit(String reservationId) {
        return internalPost("/internal/inventory/reservations/" + reservationId + "/commit", Map.of());
    }

    private WebTestClient.ResponseSpec release(String reservationId) {
        return internalPost("/internal/inventory/reservations/" + reservationId + "/release", Map.of());
    }

    private WebTestClient.ResponseSpec returns(String orderId, List<Map<String, Object>> items) {
        return internalPost("/internal/inventory/returns", Map.of("orderId", orderId, "items", items));
    }

    private WebTestClient.ResponseSpec internalPost(String path, Object body) {
        return webTestClient.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient asStoreOwner(String userId) {
        return webTestClient.mutate().defaultHeaders(GatewayUser.vendor(userId, "store:manage")).build();
    }

    private WebTestClient asInventoryReader() {
        return webTestClient.mutate().defaultHeaders(GatewayUser.admin(Ids.newId(), "inventory:read")).build();
    }

    private void assertStock(String productId, int available, int reserved) {
        StepVerifier.create(inventoryItems.findByProductId(productId))
                .assertNext(item -> assertThat(item)
                        .extracting(InventoryItem::availableQuantity, InventoryItem::reservedQuantity)
                        .containsExactly(available, reserved))
                .expectComplete()
                .verify(TIMEOUT);
    }

    private static CreateReservationRequest reservation(String orderId, String productId, int quantity) {
        return new CreateReservationRequest(orderId, List.of(new StockItemRequest(productId, quantity)), null);
    }

    private static Map<String, Object> line(String productId, int quantity) {
        return Map.of("productId", productId, "quantity", quantity);
    }

    private static MappingBuilder vendor(String userId, String vendorId) {
        return get(urlEqualTo("/internal/vendors/by-user/" + userId)).willReturn(aResponse()
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"id\":\"" + vendorId + "\",\"userId\":\"" + userId
                        + "\",\"storeName\":\"Store\",\"status\":\"APPROVED\"}"));
    }

    private static WireMockServer startRemote() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }
}
