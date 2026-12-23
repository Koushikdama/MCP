package com.shopmcp.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.repository.OrderSearchCriteria;
import com.shopmcp.order.support.GatewayHeaders;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@SpringBootTest(properties = {"shopmcp.scheduling.enabled=false", "shopmcp.firebase.project-id=demo-order-test"})
@AutoConfigureWebTestClient
class OrderScopingTest {

    private static final String ORDERS = "/api/orders";
    private static final String ORDER = "/api/orders/{id}";
    private static final String CANCEL = "/api/orders/{id}/cancel";
    private static final String READ = "orders:read";
    private static final String MANAGE = "orders:manage";
    private static final String OWN_READ = "orders:read:own";
    private static final String OWN_CANCEL = "orders:cancel:own";
    private static final String FRAUD_REASON = "{\"reason\":\"Fraudulent account use\"}";

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private Firestore firestore;

    @MockitoBean
    private OrderRepository orderRepository;

    @MockitoBean
    private InventoryClient inventoryClient;

    @MockitoBean
    private PaymentClient paymentClient;

    @MockitoBean
    private NotificationClient notificationClient;

    private OrderStore store;

    @BeforeEach
    void setUp() {
        store = new OrderStore(orderRepository);
        when(inventoryClient.release(anyString())).thenReturn(Mono.empty());
        when(notificationClient.send(any())).thenReturn(Mono.empty());
    }

    @Test
    void readerListsAllOrdersWithStaffFields() {
        Order foreign = store.save(TestData.confirmedOrder(TestData.OTHER_USER_ID));
        OrderSearchCriteria criteria = new OrderSearchCriteria(OrderStatus.CONFIRMED, TestData.OTHER_USER_ID, null,
                null, null);
        when(orderRepository.search(eq(criteria), any(), any())).thenReturn(Flux.just(foreign));
        when(orderRepository.countMatching(criteria)).thenReturn(Mono.just(1L));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).get()
                .uri(ORDERS + "?status=CONFIRMED&userId=" + TestData.OTHER_USER_ID)
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(foreign.getId())
                .jsonPath("$.content[0].userId").isEqualTo(TestData.OTHER_USER_ID)
                .jsonPath("$.content[0].updatedAt").exists();

        verify(orderRepository, never()).findByUser(anyString(), any(), any(), any());
    }

    @Test
    void callerWithoutReadListsOnlyOwnOrders() {
        Order own = store.save(TestData.pendingOrder(TestData.USER_ID));
        when(orderRepository.findByUser(eq(TestData.USER_ID), isNull(), any(), any())).thenReturn(Flux.just(own));
        when(orderRepository.countByUser(TestData.USER_ID, null)).thenReturn(Mono.just(1L));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri(ORDERS)
                .headers(GatewayHeaders.permissions(OWN_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content.length()").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(own.getId())
                .jsonPath("$.content[0].userId").doesNotExist()
                .jsonPath("$.content[0].updatedAt").doesNotExist();

        verify(orderRepository, never()).search(any(), any(), any());
    }

    @Test
    void callerWithoutReadCannotFilterByAnotherUser() {
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get()
                .uri(ORDERS + "?userId=" + TestData.OTHER_USER_ID)
                .headers(GatewayHeaders.permissions(OWN_READ))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("userId");

        verify(orderRepository, never()).search(any(), any(), any());
        verify(orderRepository, never()).findByUser(anyString(), any(), any(), any());
    }

    @Test
    void readerGetsAnyOrderWithStaffFields() {
        Order foreign = store.save(TestData.confirmedOrder(TestData.OTHER_USER_ID));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).get().uri(ORDER, foreign.getId())
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(TestData.OTHER_USER_ID)
                .jsonPath("$.reservationId").isEqualTo(TestData.RESERVATION_ID)
                .jsonPath("$.statusHistory[0].changedBy").isEqualTo(TestData.OTHER_USER_ID);
    }

    @Test
    void callerWithoutReadGetsOwnOrderOnly() {
        Order own = store.save(TestData.confirmedOrder(TestData.USER_ID));
        Order foreign = store.save(TestData.confirmedOrder(TestData.OTHER_USER_ID));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri(ORDER, foreign.getId())
                .headers(GatewayHeaders.permissions(OWN_READ))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("ORDER_NOT_FOUND");
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri(ORDER, own.getId())
                .headers(GatewayHeaders.permissions(OWN_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(own.getId())
                .jsonPath("$.userId").doesNotExist()
                .jsonPath("$.reservationId").doesNotExist()
                .jsonPath("$.statusHistory[0].changedBy").doesNotExist();
    }

    @Test
    void adminRoleWithoutReadPermissionDoesNotWidenTheScope() {
        Order foreign = store.save(TestData.confirmedOrder(TestData.OTHER_USER_ID));

        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).get().uri(ORDER, foreign.getId())
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void managerCancelsAnyOrder() {
        Order foreign = store.save(TestData.pendingOrder(TestData.OTHER_USER_ID));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).post().uri(CANCEL, foreign.getId())
                .headers(GatewayHeaders.permissions(MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(FRAUD_REASON)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("CANCELLED")
                .jsonPath("$.cancellationReason").isEqualTo("ADMIN_CANCELLED")
                .jsonPath("$.userId").isEqualTo(TestData.OTHER_USER_ID);

        assertThat(store.get(foreign.getId()).getCancellationReason()).isEqualTo(CancellationReason.ADMIN_CANCELLED);
    }

    @Test
    void managerCancelWithoutAReasonIsInvalid() {
        Order foreign = store.save(TestData.pendingOrder(TestData.OTHER_USER_ID));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).post().uri(CANCEL, foreign.getId())
                .headers(GatewayHeaders.permissions(MANAGE))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("reason");
        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).post().uri(CANCEL, foreign.getId())
                .headers(GatewayHeaders.permissions(MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"no\"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");

        assertThat(store.get(foreign.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void callerWithoutManageCancelsOwnOrdersOnly() {
        Order own = store.save(TestData.pendingOrder(TestData.USER_ID));
        Order foreign = store.save(TestData.pendingOrder(TestData.OTHER_USER_ID));

        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CANCEL, foreign.getId())
                .headers(GatewayHeaders.permissions(OWN_CANCEL))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(FRAUD_REASON)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("ORDER_NOT_FOUND");
        webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).post().uri(CANCEL, own.getId())
                .headers(GatewayHeaders.permissions(OWN_CANCEL))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("CANCELLED")
                .jsonPath("$.cancellationReason").isEqualTo("USER_REQUESTED")
                .jsonPath("$.userId").doesNotExist();

        assertThat(store.get(foreign.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }
}
