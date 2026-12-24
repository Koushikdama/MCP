package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.dto.request.ShipItemRequest;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.ChangedByRole;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.FulfilmentNotFoundException;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.exception.VendorNotActiveException;
import com.shopmcp.order.mapper.FulfilmentMapper;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.FulfilmentRepository;
import com.shopmcp.order.repository.FulfilmentSearchCriteria;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class FulfilmentServiceTest {

    private static final ShipItemRequest DELHIVERY = new ShipItemRequest("Delhivery", "DLV4839201776IN");
    private static final ShipItemRequest BLUE_DART = new ShipItemRequest("Blue Dart", "BD77120934IN");
    private static final PageQuery PAGE = PageQuery.of(0, 20);
    private static final Instant FROM = Instant.parse("2026-10-01T00:00:00Z");

    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private final StoreContextService storeContextService = mock(StoreContextService.class);
    private final OrderStore store = new OrderStore();
    private final FulfilmentRepository fulfilmentRepository = store.fulfilments();
    private FulfilmentService service;

    @BeforeEach
    void setUp() {
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(storeContextService.requireOwnStoreId(TestData.VENDOR_A_USER)).thenReturn(Mono.just(TestData.VENDOR_A));
        when(storeContextService.requireOwnStoreId(TestData.VENDOR_B_USER)).thenReturn(Mono.just(TestData.VENDOR_B));
        OrderMapper orderMapper = new OrderMapper();
        service = new FulfilmentService(store.repository(), fulfilmentRepository, storeContextService,
                new OrderStateMachine(),
                new EarningCalculator(TestData.orderProperties()), new OrderNotifier(notificationClient), orderMapper,
                new FulfilmentMapper(orderMapper), TestData.CLOCK);
    }

    @Test
    void partialShipmentThenFullShipment() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        OrderItem acmeItem = order.itemsOf(TestData.VENDOR_A).getFirst();
        OrderItem kitchenItem = order.itemsOf(TestData.VENDOR_B).getFirst();

        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_A_USER), acmeItem.getId(), DELHIVERY))
                .assertNext(response -> {
                    assertThat(response.id()).isEqualTo(acmeItem.getId());
                    assertThat(response.orderId()).isEqualTo(order.getId());
                    assertThat(response.orderStatus()).isEqualTo(OrderStatus.PARTIALLY_SHIPPED);
                    assertThat(response.status()).isEqualTo(FulfilmentStatus.SHIPPED);
                    assertThat(response.trackingNumber()).isEqualTo("DLV4839201776IN");
                    assertThat(response.shippedAt()).isEqualTo(TestData.NOW);
                    assertThat(response.lineTotal()).isEqualByComparingTo("1299.00");
                    assertThat(response.userId()).isNull();
                })
                .verifyComplete();

        Order partial = store.get(order.getId());
        assertThat(partial.getStatusHistory().getLast().reason()).isEqualTo("Item ACME-EB-141 shipped via Delhivery");
        assertThat(partial.getStatusHistory().getLast().changedByRole()).isEqualTo(ChangedByRole.VENDOR);
        assertThat(partial.getShippedAt()).isNull();

        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_B_USER), kitchenItem.getId(), BLUE_DART))
                .assertNext(response -> {
                    assertThat(response.orderStatus()).isEqualTo(OrderStatus.SHIPPED);
                    assertThat(response.id()).isEqualTo(kitchenItem.getId());
                })
                .verifyComplete();

        Order shipped = store.get(order.getId());
        assertThat(shipped.getShippedAt()).isEqualTo(TestData.NOW);
        verify(notificationClient).send(argThat(n -> "ORDER_SHIPPED".equals(n.type())
                && n.message().contains("Blue Dart")));
    }

    @Test
    void ownerCannotShipAnotherShopsLine() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        OrderItem acmeItem = order.itemsOf(TestData.VENDOR_A).getFirst();

        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_B_USER), acmeItem.getId(), BLUE_DART))
                .expectError(FulfilmentNotFoundException.class)
                .verify();

        assertThat(store.get(order.getId()).findItem(acmeItem.getId()).orElseThrow().getFulfilmentStatus())
                .isEqualTo(FulfilmentStatus.PENDING);
        verify(notificationClient, never()).send(any());
    }

    @Test
    void shippingTwiceIsRejected() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        String itemId = order.itemsOf(TestData.VENDOR_A).getFirst().getId();
        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_A_USER), itemId, DELHIVERY))
                .expectNextCount(1).verifyComplete();

        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_A_USER), itemId, DELHIVERY))
                .expectError(InvalidOrderStateException.class)
                .verify();
    }

    @Test
    void cancelledOrderCannotShip() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        order.cancel(null, "Cancelled", Actor.system(), TestData.NOW);
        store.save(order);

        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_A_USER),
                        order.itemsOf(TestData.VENDOR_A).getFirst().getId(), DELHIVERY))
                .expectError(InvalidOrderStateException.class)
                .verify();
    }

    @Test
    void unpaidOrderHasNoFulfilments() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));

        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_A_USER),
                        order.itemsOf(TestData.VENDOR_A).getFirst().getId(), DELHIVERY))
                .expectError(FulfilmentNotFoundException.class)
                .verify();
    }

    @Test
    void unknownFulfilmentIsNotFound() {
        StepVerifier.create(service.ship(TestData.vendorUser(TestData.VENDOR_A_USER), Ids.newId(), DELHIVERY))
                .expectError(FulfilmentNotFoundException.class)
                .verify();
    }

    @Test
    void callerWithoutAnApprovedStoreCannotShip() {
        when(storeContextService.requireOwnStoreId(TestData.USER_ID))
                .thenReturn(Mono.error(new VendorNotActiveException()));

        StepVerifier.create(service.ship(TestData.user(TestData.USER_ID), Ids.newId(), DELHIVERY))
                .expectError(VendorNotActiveException.class)
                .verify();
    }

    @Test
    void ownerGetsOwnLineWithoutTheBuyer() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        String itemId = order.itemsOf(TestData.VENDOR_B).getFirst().getId();

        StepVerifier.create(service.get(TestData.vendorUser(TestData.VENDOR_B_USER), itemId))
                .assertNext(response -> {
                    assertThat(response.productId()).isEqualTo(TestData.PRODUCT_B);
                    assertThat(response.quantity()).isEqualTo(2);
                    assertThat(response.lineTotal()).isEqualByComparingTo("1348.00");
                    assertThat(response.shippingAddress().city()).isEqualTo("Bengaluru");
                    assertThat(response.vendorId()).isEqualTo(TestData.VENDOR_B);
                    assertThat(response.userId()).isNull();
                })
                .verifyComplete();
        StepVerifier.create(service.get(TestData.vendorUser(TestData.VENDOR_A_USER), itemId))
                .expectError(FulfilmentNotFoundException.class)
                .verify();
    }

    @Test
    void readerGetsAnyLineWithTheBuyer() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        String itemId = order.itemsOf(TestData.VENDOR_A).getFirst().getId();

        StepVerifier.create(service.get(TestData.staff(Permission.ORDERS_READ.value()), itemId))
                .assertNext(response -> assertThat(response.userId()).isEqualTo(TestData.USER_ID))
                .verifyComplete();
        verifyNoInteractions(storeContextService);
    }

    @Test
    void ownerListIsScopedToOwnStore() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        Fulfilment line = store.fulfilment(order.itemsOf(TestData.VENDOR_A).getFirst().getId());
        FulfilmentSearchCriteria criteria = new FulfilmentSearchCriteria(TestData.VENDOR_A, order.getId(),
                FulfilmentStatus.PENDING, FROM, null);
        when(fulfilmentRepository.search(criteria, PAGE)).thenReturn(Flux.just(line));
        when(fulfilmentRepository.countMatching(criteria)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.list(TestData.vendorUser(TestData.VENDOR_A_USER),
                        new FulfilmentFilter(null, order.getId(), FulfilmentStatus.PENDING, FROM, null), PAGE))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(1);
                    assertThat(page.content()).singleElement().satisfies(response -> {
                        assertThat(response.id()).isEqualTo(line.id());
                        assertThat(response.userId()).isNull();
                    });
                })
                .verifyComplete();
    }

    @Test
    void ownerCannotFilterByVendor() {
        StepVerifier.create(service.list(TestData.vendorUser(TestData.VENDOR_A_USER),
                        new FulfilmentFilter(TestData.VENDOR_B, null, null, null, null), PAGE))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(ValidationException.class))
                .verify();
        verifyNoInteractions(storeContextService);
    }

    @Test
    void managerDeliversAShippedOrder() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        order.getItems().forEach(item -> item.ship("Delhivery", "DLV4839201776IN", TestData.NOW));
        order.recordStatus(OrderStatus.SHIPPED, "shipped", Actor.vendor(TestData.VENDOR_A_USER), TestData.NOW);
        store.save(order);

        StepVerifier.create(service.deliver(TestData.staff(Permission.ORDERS_MANAGE.value()), order.getId()))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(OrderStatus.DELIVERED);
                    assertThat(response.deliveredAt()).isEqualTo(TestData.NOW);
                    assertThat(response.items()).extracting(item -> item.fulfilmentStatus())
                            .containsOnly(FulfilmentStatus.DELIVERED);
                    assertThat(response.statusHistory().getLast().changedBy()).isEqualTo(TestData.ADMIN_ID);
                })
                .verifyComplete();

        verify(notificationClient).send(argThat(n -> "ORDER_DELIVERED".equals(n.type())));
    }

    @Test
    void partiallyShippedOrderCannotBeDelivered() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        order.getItems().getFirst().ship("Delhivery", "DLV4839201776IN", TestData.NOW);
        order.recordStatus(OrderStatus.PARTIALLY_SHIPPED, "shipped", Actor.system(), TestData.NOW);
        store.save(order);

        StepVerifier.create(service.deliver(TestData.staff(Permission.ORDERS_MANAGE.value()), order.getId()))
                .expectError(InvalidOrderStateException.class)
                .verify();
    }

    @Test
    void deliveringAnUnknownOrderIsNotFound() {
        StepVerifier.create(service.deliver(TestData.staff(Permission.ORDERS_MANAGE.value()), Ids.newId()))
                .expectError(OrderNotFoundException.class)
                .verify();
    }
}
