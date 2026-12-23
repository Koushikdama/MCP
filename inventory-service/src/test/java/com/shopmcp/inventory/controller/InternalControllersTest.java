package com.shopmcp.inventory.controller;

import static com.shopmcp.inventory.support.Fixtures.ORDER_ID;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_A;
import static com.shopmcp.inventory.support.Fixtures.PRODUCT_B;
import static com.shopmcp.inventory.support.Fixtures.RESERVATION_ID;
import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.inventory.dto.request.CreateInventoryRequest;
import com.shopmcp.inventory.dto.request.CreateReservationRequest;
import com.shopmcp.inventory.dto.response.InventoryDto;
import com.shopmcp.inventory.dto.response.ReservationDto;
import com.shopmcp.inventory.dto.response.ReservationItemDto;
import com.shopmcp.inventory.dto.response.UnavailableItemDto;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.exception.InsufficientStockException;
import com.shopmcp.inventory.exception.InventoryAlreadyExistsException;
import com.shopmcp.inventory.exception.ReservationNotActiveException;
import com.shopmcp.inventory.exception.ReservationNotFoundException;
import com.shopmcp.inventory.security.InternalHeaders;
import com.shopmcp.inventory.service.ReservationResult;
import com.shopmcp.inventory.support.Fixtures;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

class InternalControllersTest extends ControllerTestBase {

    private static final ReservationDto RESERVATION = new ReservationDto(RESERVATION_ID, ORDER_ID,
            ReservationStatus.RESERVED, Fixtures.NOW, List.of(new ReservationItemDto(PRODUCT_A, 2)));

    @Test
    void internalEndpointsNeedNoTokenOrUser() {
        when(reservationService.commit(eq(RESERVATION_ID), isNull())).thenReturn(Mono.just(RESERVATION));

        webTestClient.post().uri("/internal/inventory/reservations/{id}/commit", RESERVATION_ID)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.reservationId").isEqualTo(RESERVATION_ID);
    }

    @Test
    void createReturnsCreatedAndConflictOnDuplicate() {
        when(inventoryService.create(any(CreateInventoryRequest.class), eq(USER_ID)))
                .thenReturn(Mono.just(new InventoryDto(PRODUCT_A, VENDOR_ID, 50, 0, 5)))
                .thenReturn(Mono.error(new InventoryAlreadyExistsException(PRODUCT_A)));
        Map<String, Object> body = Map.of("productId", PRODUCT_A, "vendorId", VENDOR_ID, "initialQuantity", 50);

        post("/internal/inventory", body).expectStatus().isCreated()
                .expectBody().jsonPath("$.availableQuantity").isEqualTo(50);
        post("/internal/inventory", body).expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("INVENTORY_ALREADY_EXISTS");
        post("/internal/inventory", Map.of("productId", PRODUCT_A, "vendorId", VENDOR_ID,
                "initialQuantity", 100_001)).expectStatus().isBadRequest();
    }

    @Test
    void availabilityAcceptsAtMostOneHundredIds() {
        List<String> ids = IntStream.range(0, 101).mapToObj(index -> UUID.randomUUID().toString())
                .toList();

        post("/internal/inventory/availability", Map.of("productIds", ids)).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
        post("/internal/inventory/availability", Map.of("productIds", List.of())).expectStatus().isBadRequest();
    }

    @Test
    void reserveAnswersCreatedForNewAndOkForReplay() {
        when(reservationService.reserve(any(CreateReservationRequest.class), eq(USER_ID)))
                .thenReturn(Mono.just(new ReservationResult(RESERVATION, true)))
                .thenReturn(Mono.just(new ReservationResult(RESERVATION, false)));
        Map<String, Object> body = Map.of("orderId", ORDER_ID, "items", List.of(line(PRODUCT_A, 2)));

        post("/internal/inventory/reservations", body).expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.reservationId").isEqualTo(RESERVATION_ID)
                .jsonPath("$.status").isEqualTo("RESERVED")
                .jsonPath("$.items[0].quantity").isEqualTo(2);
        post("/internal/inventory/reservations", body).expectStatus().isOk();
    }

    @Test
    void reserveRejectsDuplicateProductsAndBadTtl() {
        post("/internal/inventory/reservations", Map.of("orderId", ORDER_ID,
                "items", List.of(line(PRODUCT_A, 1), line(PRODUCT_A, 2))))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("items");
        post("/internal/inventory/reservations", Map.of("orderId", ORDER_ID,
                "items", List.of(line(PRODUCT_A, 1)), "ttlMinutes", 61))
                .expectStatus().isBadRequest();

        verifyNoInteractions(reservationService);
    }

    @Test
    void insufficientStockCarriesUnavailableItems() {
        when(reservationService.reserve(any(CreateReservationRequest.class), any()))
                .thenReturn(Mono.error(new InsufficientStockException(
                        List.of(new UnavailableItemDto(PRODUCT_B, 5, 3)))));

        post("/internal/inventory/reservations", Map.of("orderId", ORDER_ID,
                "items", List.of(line(PRODUCT_B, 5))))
                .expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.code").isEqualTo("INSUFFICIENT_STOCK")
                .jsonPath("$.detail").isEqualTo("1 item(s) cannot be reserved.")
                .jsonPath("$.unavailableItems[0].productId").isEqualTo(PRODUCT_B)
                .jsonPath("$.unavailableItems[0].requested").isEqualTo(5)
                .jsonPath("$.unavailableItems[0].available").isEqualTo(3);
    }

    @Test
    void commitAndReleaseMapReservationErrors() {
        when(reservationService.commit(RESERVATION_ID, USER_ID))
                .thenReturn(Mono.error(new ReservationNotFoundException("reservation " + RESERVATION_ID)));
        when(reservationService.release(RESERVATION_ID, USER_ID))
                .thenReturn(Mono.error(new ReservationNotActiveException("committed")));

        post("/internal/inventory/reservations/" + RESERVATION_ID + "/commit", Map.of())
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_FOUND");
        post("/internal/inventory/reservations/" + RESERVATION_ID + "/release", Map.of())
                .expectStatus().isEqualTo(HttpStatus.CONFLICT)
                .expectBody().jsonPath("$.code").isEqualTo("RESERVATION_NOT_ACTIVE");
        post("/internal/inventory/reservations/not-a-uuid/commit", Map.of())
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void returnsValidateTheBody() {
        post("/internal/inventory/returns", Map.of("orderId", ORDER_ID, "items", List.of(line(PRODUCT_A, 0))))
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verifyNoInteractions(stockReturnService);
    }

    private WebTestClient.ResponseSpec post(String path, Object body) {
        return webTestClient.post().uri(path)
                .header(InternalHeaders.USER_ID, USER_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private static Map<String, Object> line(String productId, int quantity) {
        return Map.of("productId", productId, "quantity", quantity);
    }
}
