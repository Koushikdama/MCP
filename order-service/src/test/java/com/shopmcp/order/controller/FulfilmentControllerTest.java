package com.shopmcp.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.exception.FulfilmentNotFoundException;
import com.shopmcp.order.exception.VendorNotActiveException;
import com.shopmcp.order.support.GatewayHeaders;
import com.shopmcp.order.support.TestData;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import reactor.core.publisher.Mono;

class FulfilmentControllerTest extends ControllerTestBase {

    private static final String FULFILMENTS = "/api/fulfilments";
    private static final String FULFILMENT = "/api/fulfilments/{id}";
    private static final String SHIP = "/api/fulfilments/{id}/ship";
    private static final String STORE_MANAGE = "store:manage";
    private static final String SHIP_BODY = "{\"carrier\":\"Delhivery\",\"trackingNumber\":\"DLV4839201776IN\"}";

    @Test
    void callerWithoutAnApprovedStoreIsForbidden() {
        when(fulfilmentService.list(any(), any(), any())).thenReturn(Mono.error(new VendorNotActiveException()));

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENTS)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_ACTIVE");
    }

    @Test
    void listReturnsThePagedLines() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        Fulfilment line = Fulfilment.of(order, order.itemsOf(TestData.VENDOR_A).getFirst());
        when(fulfilmentService.list(any(), any(), any()))
                .thenReturn(Mono.just(PageResponse.of(List.of(FULFILMENT_MAPPER.toResponse(line)), 0, 20, 1)));

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENTS + "?status=PENDING")
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(line.id())
                .jsonPath("$.content[0].orderId").isEqualTo(order.getId())
                .jsonPath("$.content[0].orderNumber").isEqualTo(order.getOrderNumber())
                .jsonPath("$.content[0].productId").isEqualTo(TestData.PRODUCT_A)
                .jsonPath("$.content[0].status").isEqualTo("PENDING")
                .jsonPath("$.content[0].shippingAddress.fullName").isEqualTo("Asha Rao")
                .jsonPath("$.content[0].userId").doesNotExist()
                .jsonPath("$.content[0].totalAmount").doesNotExist();
    }

    @Test
    void anotherStoresLineIsNotFound() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        String lineId = order.itemsOf(TestData.VENDOR_A).getFirst().getId();
        when(fulfilmentService.get(any(), eq(lineId))).thenReturn(Mono.error(new FulfilmentNotFoundException(lineId)));

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_B_USER)).get().uri(FULFILMENT, lineId)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("FULFILMENT_NOT_FOUND");
    }

    @Test
    void malformedFulfilmentIdIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENT, "not-a-uuid")
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("fulfilmentId");

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void unknownStatusIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENTS + "?status=LOST")
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("status");

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void reversedDateRangeIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get()
                .uri(FULFILMENTS + "?from=2026-10-02T00:00:00Z&to=2026-10-01T00:00:00Z")
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("to");

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void trackingNumberIsValidated() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).post()
                .uri(SHIP, order.getItems().getFirst().getId())
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"carrier\":\"Delhivery\",\"trackingNumber\":\"#1\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verifyNoInteractions(fulfilmentService);
    }

    @Test
    void shipReturnsTheShippedLine() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        OrderItem item = order.itemsOf(TestData.VENDOR_A).getFirst();
        item.ship("Delhivery", "DLV4839201776IN", TestData.NOW);
        when(fulfilmentService.ship(any(), eq(item.getId()), any()))
                .thenReturn(Mono.just(FULFILMENT_MAPPER.toResponse(Fulfilment.of(order, item))));

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).post().uri(SHIP, item.getId())
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SHIP_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(item.getId())
                .jsonPath("$.orderId").isEqualTo(order.getId())
                .jsonPath("$.status").isEqualTo("SHIPPED")
                .jsonPath("$.trackingNumber").isEqualTo("DLV4839201776IN");
    }
}
