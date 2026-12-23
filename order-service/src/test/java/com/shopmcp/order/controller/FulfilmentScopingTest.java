package com.shopmcp.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.VendorNotActiveException;
import com.shopmcp.order.repository.FulfilmentRepository;
import com.shopmcp.order.repository.FulfilmentSearchCriteria;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.service.StoreContextService;
import com.shopmcp.order.support.GatewayHeaders;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import java.time.Instant;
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
class FulfilmentScopingTest {

    private static final String FULFILMENTS = "/api/fulfilments";
    private static final String FULFILMENT = "/api/fulfilments/{id}";
    private static final String SHIP = "/api/fulfilments/{id}/ship";
    private static final String READ = "orders:read";
    private static final String STORE_MANAGE = "store:manage";
    private static final String SHIP_BODY = "{\"carrier\":\"Delhivery\",\"trackingNumber\":\"DLV4839201776IN\"}";
    private static final Instant FROM = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-01T00:00:00Z");

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private Firestore firestore;

    @MockitoBean
    private OrderRepository orderRepository;

    @MockitoBean
    private FulfilmentRepository fulfilmentRepository;

    @MockitoBean
    private StoreContextService storeContextService;

    @MockitoBean
    private NotificationClient notificationClient;

    private OrderStore store;

    @BeforeEach
    void setUp() {
        store = new OrderStore(orderRepository);
        store.fulfilments(fulfilmentRepository);
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(storeContextService.requireOwnStoreId(TestData.VENDOR_A_USER)).thenReturn(Mono.just(TestData.VENDOR_A));
        when(storeContextService.requireOwnStoreId(TestData.VENDOR_B_USER)).thenReturn(Mono.just(TestData.VENDOR_B));
        when(storeContextService.requireOwnStoreId(TestData.ADMIN_ID))
                .thenReturn(Mono.error(new VendorNotActiveException()));
    }

    @Test
    void ownerListsOnlyOwnStoreLines() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        Fulfilment line = store.fulfilment(order.itemsOf(TestData.VENDOR_A).getFirst().getId());
        FulfilmentSearchCriteria criteria = new FulfilmentSearchCriteria(TestData.VENDOR_A, null,
                FulfilmentStatus.PENDING, null, null);
        when(fulfilmentRepository.search(eq(criteria), any())).thenReturn(Flux.just(line));
        when(fulfilmentRepository.countMatching(criteria)).thenReturn(Mono.just(1L));

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENTS + "?status=PENDING")
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.content[0].id").isEqualTo(line.id())
                .jsonPath("$.content[0].vendorId").isEqualTo(TestData.VENDOR_A)
                .jsonPath("$.content[0].userId").doesNotExist();
    }

    @Test
    void ownerGetsOwnLineAndAnotherStoresLineIsNotFound() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        String ownLine = order.itemsOf(TestData.VENDOR_A).getFirst().getId();
        String foreignLine = order.itemsOf(TestData.VENDOR_B).getFirst().getId();

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENT, foreignLine)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("FULFILMENT_NOT_FOUND");
        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri(FULFILMENT, ownLine)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(ownLine)
                .jsonPath("$.orderId").isEqualTo(order.getId())
                .jsonPath("$.sku").isEqualTo("ACME-EB-141")
                .jsonPath("$.userId").doesNotExist();
    }

    @Test
    void readerListsAcrossStoresWithFilters() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        Fulfilment line = store.fulfilment(order.itemsOf(TestData.VENDOR_B).getFirst().getId());
        FulfilmentSearchCriteria criteria = new FulfilmentSearchCriteria(TestData.VENDOR_B, order.getId(),
                FulfilmentStatus.PENDING, FROM, TO);
        when(fulfilmentRepository.search(eq(criteria), any())).thenReturn(Flux.just(line));
        when(fulfilmentRepository.countMatching(criteria)).thenReturn(Mono.just(1L));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).get()
                .uri(uriBuilder -> uriBuilder.path(FULFILMENTS)
                        .queryParam("vendorId", TestData.VENDOR_B)
                        .queryParam("orderId", order.getId())
                        .queryParam("status", "PENDING")
                        .queryParam("from", FROM.toString())
                        .queryParam("to", TO.toString())
                        .build())
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].id").isEqualTo(line.id())
                .jsonPath("$.content[0].vendorId").isEqualTo(TestData.VENDOR_B)
                .jsonPath("$.content[0].userId").isEqualTo(TestData.USER_ID);

        verifyNoInteractions(storeContextService);
    }

    @Test
    void readerGetsAnyLineWithTheBuyer() {
        Order order = store.save(TestData.confirmedOrder(TestData.OTHER_USER_ID));
        String line = order.itemsOf(TestData.VENDOR_A).getFirst().getId();

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).get().uri(FULFILMENT, line)
                .headers(GatewayHeaders.permissions(READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.userId").isEqualTo(TestData.OTHER_USER_ID);
    }

    @Test
    void ownerCannotUseStaffOnlyFilters() {
        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get()
                .uri(FULFILMENTS + "?vendorId=" + TestData.VENDOR_B)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("vendorId");

        verify(fulfilmentRepository, never()).search(any(), any());
    }

    @Test
    void adminRoleWithoutReadPermissionDoesNotWidenTheScope() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));

        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).get()
                .uri(FULFILMENT, order.getItems().getFirst().getId())
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_ACTIVE");
    }

    @Test
    void ownerShipsOwnLine() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        String line = order.itemsOf(TestData.VENDOR_A).getFirst().getId();

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).post().uri(SHIP, line)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SHIP_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(line)
                .jsonPath("$.status").isEqualTo("SHIPPED")
                .jsonPath("$.carrier").isEqualTo("Delhivery")
                .jsonPath("$.orderStatus").isEqualTo("PARTIALLY_SHIPPED")
                .jsonPath("$.userId").doesNotExist();

        Order stored = store.get(order.getId());
        assertThat(stored.getStatus()).isEqualTo(OrderStatus.PARTIALLY_SHIPPED);
        assertThat(stored.getStatusHistory().getLast().changedBy()).isEqualTo(TestData.VENDOR_A_USER);
        verify(notificationClient).send(argThat(n -> "ORDER_SHIPPED".equals(n.type())));
    }

    @Test
    void shippingAShippedLineConflicts() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        OrderItem item = order.itemsOf(TestData.VENDOR_A).getFirst();
        item.ship("Blue Dart", "BD77120934IN", TestData.NOW);
        order.recordStatus(OrderStatus.PARTIALLY_SHIPPED, "Shipped", Actor.vendor(TestData.VENDOR_A_USER),
                TestData.NOW);
        store.save(order);

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).post().uri(SHIP, item.getId())
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SHIP_BODY)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_ORDER_STATE");

        assertThat(store.get(order.getId()).findItem(item.getId()).orElseThrow().getCarrier()).isEqualTo("Blue Dart");
        verify(notificationClient, never()).send(any());
    }

    @Test
    void nonOwnerShipIsNotFound() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        String line = order.itemsOf(TestData.VENDOR_A).getFirst().getId();

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_B_USER)).post().uri(SHIP, line)
                .headers(GatewayHeaders.permissions(STORE_MANAGE))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SHIP_BODY)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("FULFILMENT_NOT_FOUND");

        assertThat(store.get(order.getId()).findItem(line).orElseThrow().getFulfilmentStatus())
                .isEqualTo(FulfilmentStatus.PENDING);
        verify(orderRepository, never()).update(anyString(), any());
    }

    @Test
    void readerWithoutAStoreCannotShip() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));

        webTestClient.mutateWith(GatewayHeaders.staff(TestData.ADMIN_ID)).post()
                .uri(SHIP, order.getItems().getFirst().getId())
                .headers(GatewayHeaders.permissions(READ))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(SHIP_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_ACTIVE");

        verify(orderRepository, never()).update(anyString(), any());
    }
}
