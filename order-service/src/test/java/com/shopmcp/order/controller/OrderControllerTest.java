package com.shopmcp.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.order.dto.request.CheckoutRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.IdempotencyKeyReusedException;
import com.shopmcp.order.exception.IdempotencyRequestInProgressException;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.service.IdempotentResult;
import com.shopmcp.order.service.OrderFilter;
import com.shopmcp.order.service.OrderQueryService;
import com.shopmcp.order.support.GatewayHeaders;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.web.PageQuery;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import reactor.core.publisher.Mono;

class OrderControllerTest extends ControllerTestBase {

    private static final String ORDERS = "/api/orders";
    private static final String CHECKOUT = "/api/orders/checkout";
    private static final String READ = "orders:read";
    private static final String MANAGE = "orders:manage";
    private static final String OWN_READ = "orders:read:own";
    private static final String CHECKOUT_BODY = "{\"addressId\":\"" + TestData.ADDRESS_ID + "\"}";
    private static final String PAY_BODY = "{\"method\":\"CARD\",\"cardToken\":\"tok_visa\"}";

    @Test
    void missingUserIdIsUnauthorized() {
        webTestClient.get().uri(ORDERS).exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void checkoutReturnsCreatedWithLocation() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        when(checkoutService.checkout(any(CurrentUser.class), eq(TestData.IDEMPOTENCY_KEY), any(CheckoutRequest.class)))
                .thenReturn(Mono.just(IdempotentResult.created(ORDER_MAPPER.toResponse(order), order.getId())));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CHECKOUT_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().location("/api/orders/" + order.getId())
                .expectHeader().doesNotExist(IdempotentResponses.REPLAYED_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo("PENDING_PAYMENT")
                .jsonPath("$.totalAmount").isEqualTo(2647.00)
                .jsonPath("$.items.length()").isEqualTo(2);
    }

    @Test
    void replayedCheckoutCarriesTheReplayHeader() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        when(checkoutService.checkout(any(), any(), any()))
                .thenReturn(Mono.just(IdempotentResult.replay(201, ORDER_MAPPER.toResponse(order), order.getId())));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CHECKOUT_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().valueEquals(IdempotentResponses.REPLAYED_HEADER, "true")
                .expectBody().jsonPath("$.id").isEqualTo(order.getId());
    }

    @Test
    void missingIdempotencyKeyIsRejected() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CHECKOUT_BODY)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_MISSING");

        verifyNoInteractions(checkoutService);
    }

    @Test
    void idempotencyKeyMustBeAUuid() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, "not-a-uuid")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CHECKOUT_BODY)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verifyNoInteractions(checkoutService);
    }

    @Test
    void reusedKeyWithDifferentBodyIsUnprocessable() {
        when(checkoutService.checkout(any(), any(), any())).thenReturn(Mono.error(new IdempotencyKeyReusedException()));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CHECKOUT_BODY)
                .exchange()
                .expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void requestStillInProgressAsksToRetry() {
        when(checkoutService.checkout(any(), any(), any()))
                .thenReturn(Mono.error(new IdempotencyRequestInProgressException()));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(CHECKOUT_BODY)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectHeader().valueEquals("Retry-After", "1")
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_REQUEST_IN_PROGRESS");
    }

    @Test
    void checkoutValidatesTheBody() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CHECKOUT)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"addressId\":\"home\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("addressId");
    }

    @Test
    void replayedDeclineIsAProblemDocument() {
        String orderId = TestData.pendingOrder(TestData.USER_ID).getId();
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("status", 402);
        problem.put("code", "PAYMENT_DECLINED");
        problem.put("paymentId", TestData.PAYMENT_ID);
        when(paymentService.pay(any(), eq(orderId), eq(TestData.IDEMPOTENCY_KEY), any()))
                .thenReturn(Mono.just(IdempotentResult.replay(402, problem, orderId)));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri("/api/orders/{id}/pay", orderId)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PAY_BODY)
                .exchange()
                .expectStatus().isEqualTo(402)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().valueEquals(IdempotentResponses.REPLAYED_HEADER, "true")
                .expectBody().jsonPath("$.code").isEqualTo("PAYMENT_DECLINED");
    }

    @Test
    void paymentRequiresAMethod() {
        String orderId = TestData.pendingOrder(TestData.USER_ID).getId();

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri("/api/orders/{id}/pay", orderId)
                .header(IdempotentResponses.IDEMPOTENCY_KEY, TestData.IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verifyNoInteractions(paymentService);
    }

    @Test
    void paymentWithoutKeyIsRejected() {
        String orderId = TestData.pendingOrder(TestData.USER_ID).getId();

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri("/api/orders/{id}/pay", orderId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(PAY_BODY)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_MISSING");
    }

    @Test
    void anotherUsersOrderIsNotFound() {
        Order order = TestData.pendingOrder(TestData.OTHER_USER_ID);
        when(queryService.get(argThat(user -> TestData.USER_ID.equals(user.userId())), eq(order.getId())))
                .thenReturn(Mono.error(new OrderNotFoundException(order.getId())));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri("/api/orders/{id}", order.getId())
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("ORDER_NOT_FOUND");
    }

    @Test
    void orderIdMustBeAUuid() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri("/api/orders/ORD-1")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void listsMyOrdersWithFilters() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        PageQuery page = PageQuery.of(1, 5);
        when(queryService.list(argThat(user -> TestData.USER_ID.equals(user.userId())),
                eq(OrderFilter.byStatus(OrderStatus.PENDING_PAYMENT)), eq(page), eq(OrderQueryService.DEFAULT_SORT)))
                .thenReturn(Mono.just(PageResponse.of(List.of(ORDER_MAPPER.toSummary(order)), page, 1)));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get()
                .uri("/api/orders?status=PENDING_PAYMENT&page=1&size=5")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].orderNumber").isEqualTo(order.getOrderNumber())
                .jsonPath("$.totalElements").isEqualTo(1);
    }

    @Test
    void unknownStatusFilterIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri("/api/orders?status=LOST")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void oversizedPageIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri("/api/orders?size=500")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void unknownSortFieldIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri("/api/orders?sort=userId,asc")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void cancelWithoutBodyUsesTheDefaultReason() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        when(cancellationService.cancel(any(), eq(order.getId()), isNull()))
                .thenReturn(Mono.just(ORDER_MAPPER.toResponse(order)));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post()
                .uri("/api/orders/{id}/cancel", order.getId())
                .exchange()
                .expectStatus().isOk();

        verify(cancellationService).cancel(any(), eq(order.getId()), isNull());
    }

    @Test
    void cancellingAShippedOrderConflicts() {
        String orderId = TestData.pendingOrder(TestData.USER_ID).getId();
        when(cancellationService.cancel(any(), eq(orderId), any()))
                .thenReturn(Mono.error(new InvalidOrderStateException(OrderStatus.SHIPPED, "Cannot cancel.")));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post()
                .uri("/api/orders/{id}/cancel", orderId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"Changed my mind\"}")
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.code").isEqualTo("INVALID_ORDER_STATE")
                .jsonPath("$.currentStatus").isEqualTo("SHIPPED");
    }

    @Test
    void forwardedReadPermissionAndEveryFilterReachTheQueryService() {
        Order order = TestData.confirmedOrder(TestData.OTHER_USER_ID);
        PageQuery page = PageQuery.of(0, 20);
        OrderFilter filter = new OrderFilter(OrderStatus.CONFIRMED, TestData.OTHER_USER_ID, TestData.VENDOR_A,
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-31T23:59:59Z"));
        when(queryService.list(argThat(user -> user.hasPermission(Permission.ORDERS_READ)), eq(filter), eq(page),
                eq(OrderQueryService.DEFAULT_SORT)))
                .thenReturn(Mono.just(PageResponse.of(List.of(ORDER_MAPPER.toFullSummary(order)), page, 1)));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).get()
                .uri(builder -> builder.path(ORDERS)
                        .queryParam("status", "CONFIRMED")
                        .queryParam("userId", TestData.OTHER_USER_ID)
                        .queryParam("vendorId", TestData.VENDOR_A)
                        .queryParam("from", "2026-10-01T00:00:00Z")
                        .queryParam("to", "2026-10-31T23:59:59Z")
                        .build())
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].userId").isEqualTo(TestData.OTHER_USER_ID)
                .jsonPath("$.content[0].itemCount").isEqualTo(3);
    }

    @Test
    void rolesAloneGrantNoPermissions() {
        when(queryService.list(any(), any(), any(), any()))
                .thenReturn(Mono.just(PageResponse.of(List.of(), PageQuery.of(0, 20), 0)));

        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).get().uri(ORDERS)
                .exchange()
                .expectStatus().isOk();

        verify(queryService).list(argThat(user -> user.permissions().isEmpty()), any(), any(), any());
    }

    @Test
    void reversedDateRangeIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).get()
                .uri("/api/orders?from=2026-10-31T00:00:00Z&to=2026-10-01T00:00:00Z")
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verifyNoInteractions(queryService);
    }

    @Test
    void malformedDateIsInvalid() {
        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).get().uri("/api/orders?from=yesterday")
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void readerGetsTheFullView() {
        Order order = TestData.confirmedOrder(TestData.OTHER_USER_ID);
        when(queryService.get(argThat(user -> user.hasPermission(Permission.ORDERS_READ)), eq(order.getId())))
                .thenReturn(Mono.just(ORDER_MAPPER.toFullResponse(order)));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).get().uri("/api/orders/{id}", order.getId())
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(TestData.OTHER_USER_ID)
                .jsonPath("$.reservationId").isEqualTo(TestData.RESERVATION_ID)
                .jsonPath("$.statusHistory[0].changedBy").isEqualTo(TestData.OTHER_USER_ID);
    }

    @Test
    void ownViewOmitsStaffFields() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        when(queryService.get(any(), eq(order.getId()))).thenReturn(Mono.just(ORDER_MAPPER.toResponse(order)));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri("/api/orders/{id}", order.getId())
                .headers(GatewayHeaders.permissions(OWN_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(order.getId())
                .jsonPath("$.userId").doesNotExist()
                .jsonPath("$.reservationId").doesNotExist()
                .jsonPath("$.statusHistory[0].changedBy").doesNotExist();
    }

    @Test
    void managerCancelForwardsTheReasonAndPermission() {
        Order order = TestData.pendingOrder(TestData.OTHER_USER_ID);
        when(cancellationService.cancel(argThat(user -> user.hasPermission(Permission.ORDERS_MANAGE)),
                eq(order.getId()), eq("Fraudulent account use")))
                .thenReturn(Mono.just(ORDER_MAPPER.toFullResponse(order)));

        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).post()
                .uri("/api/orders/{id}/cancel", order.getId())
                .headers(GatewayHeaders.permissions(READ, MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"Fraudulent account use\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.userId").isEqualTo(TestData.OTHER_USER_ID);
    }

    @Test
    void cancelReasonLongerThan255IsInvalid() {
        String orderId = TestData.pendingOrder(TestData.USER_ID).getId();

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post()
                .uri("/api/orders/{id}/cancel", orderId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"" + "x".repeat(256) + "\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        verifyNoInteractions(cancellationService);
    }

    @Test
    void managerDelivers() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        when(fulfilmentService.deliver(argThat(user -> TestData.ADMIN_ID.equals(user.userId())), eq(order.getId())))
                .thenReturn(Mono.just(ORDER_MAPPER.toFullResponse(order)));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).post()
                .uri("/api/orders/{id}/deliver", order.getId())
                .headers(GatewayHeaders.permissions(MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(order.getId())
                .jsonPath("$.userId").isEqualTo(TestData.USER_ID);
    }

    @Test
    void deliverWithoutUserIsUnauthorized() {
        String orderId = TestData.confirmedOrder(TestData.USER_ID).getId();

        webTestClient.post().uri("/api/orders/{id}/deliver", orderId)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");

        verifyNoInteractions(fulfilmentService);
    }
}
