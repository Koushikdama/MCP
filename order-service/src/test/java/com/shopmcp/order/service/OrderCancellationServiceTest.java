package com.shopmcp.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.client.dto.PaymentDto;
import com.shopmcp.order.client.dto.ReservationDto;
import com.shopmcp.order.client.dto.StockReturnResultDto;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.ChangedByRole;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentMethod;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ReservationNotActiveException;
import com.shopmcp.order.exception.StockReturnRejectedException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.support.IdempotencyStubs;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class OrderCancellationServiceTest {

    private final InventoryClient inventoryClient = mock(InventoryClient.class);
    private final PaymentClient paymentClient = mock(PaymentClient.class);
    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private final OrderStore store = new OrderStore();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private OrderCancellationService service;

    @BeforeEach
    void setUp() {
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(inventoryClient.release(anyString())).thenReturn(Mono.empty());
        when(inventoryClient.returnStock(any())).thenReturn(Mono.just(new StockReturnResultDto("id", 2)));
        when(paymentClient.refund(anyString(), any())).thenReturn(Mono.just(refunded()));
        OrderStateMachine stateMachine = new OrderStateMachine();
        OrderNotifier notifier = new OrderNotifier(notificationClient);
        OrderMetrics metrics = new OrderMetrics(registry);
        PaymentOrchestrationService payments = new PaymentOrchestrationService(new IdempotencyStubs().service(),
                store.repository(), paymentClient, inventoryClient, stateMachine, notifier, new OrderMapper(),
                new PaymentDetailsPolicy(), TestData.orderProperties(), TestData.CLOCK);
        service = new OrderCancellationService(store.repository(), inventoryClient, paymentClient, payments,
                stateMachine, notifier, new OrderMapper(), metrics, TestData.CLOCK);
    }

    @Test
    void unpaidOrderReleasesStockThenCancels() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), "Ordered by mistake"))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(OrderStatus.CANCELLED);
                    assertThat(response.cancellationReason()).isEqualTo(CancellationReason.USER_REQUESTED);
                    assertThat(response.items()).extracting(item -> item.fulfilmentStatus())
                            .containsOnly(FulfilmentStatus.CANCELLED);
                    assertThat(response.statusHistory().getLast().reason()).isEqualTo("Ordered by mistake");
                })
                .verifyComplete();

        verify(inventoryClient).release(TestData.RESERVATION_ID);
        verify(paymentClient, never()).refund(anyString(), any());
        verify(notificationClient, times(1)).send(argThat(n -> "ORDER_CANCELLED".equals(n.type())));
    }

    @Test
    void paymentThatWonTheRaceKeepsTheOrder() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));
        when(inventoryClient.release(TestData.RESERVATION_ID))
                .thenReturn(Mono.error(new ReservationNotActiveException(TestData.RESERVATION_ID)));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .expectError(InvalidOrderStateException.class)
                .verify();

        assertThat(store.get(order.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void releaseOutageLeavesTheOrderUnchanged() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));
        when(inventoryClient.release(TestData.RESERVATION_ID)).thenReturn(Mono.error(
                new DownstreamUnavailableException("inventory-service", new IllegalStateException())));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        assertThat(store.get(order.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void paymentInProgressBlocksCancellation() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        order.setPaymentLockUntil(TestData.NOW.plusSeconds(20));
        store.save(order);

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .expectError(InvalidOrderStateException.class)
                .verify();

        verify(inventoryClient, never()).release(anyString());
    }

    @Test
    void confirmedOrderIsRefundedAndStockReturned() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(OrderStatus.CANCELLED);
                    assertThat(response.payment().status()).isEqualTo(PaymentStatusSnapshot.REFUNDED);
                    assertThat(response.cancelledAt()).isEqualTo(TestData.NOW);
                })
                .verifyComplete();

        verify(paymentClient).refund(eq(TestData.PAYMENT_ID), argThat(request ->
                request.idempotencyKey().equals("refund:" + order.getId())
                        && request.amount().compareTo(new BigDecimal("2647.00")) == 0
                        && request.reason().equals("Order cancelled by customer")));
        verify(inventoryClient).returnStock(argThat(request -> request.orderId().equals(order.getId())
                && request.items().size() == 2));
        verify(inventoryClient, never()).release(anyString());
        verify(notificationClient, times(2)).send(argThat(n -> "ORDER_CANCELLED".equals(n.type())
                && "VENDOR".equals(n.recipientType())));
    }

    @Test
    void failedRefundRestoresTheItems() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        when(paymentClient.refund(anyString(), any())).thenReturn(Mono.error(
                new DownstreamUnavailableException("payment-service", new IllegalStateException())));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .expectError(DownstreamUnavailableException.class)
                .verify();

        Order unchanged = store.get(order.getId());
        assertThat(unchanged.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(unchanged.getItems()).extracting(item -> item.getFulfilmentStatus())
                .containsOnly(FulfilmentStatus.PENDING);
        verify(inventoryClient, never()).returnStock(any());
    }

    @Test
    void rejectedStockReturnStillCancelsAndCountsTheFailure() {
        Order order = store.save(TestData.confirmedOrder(TestData.USER_ID));
        when(inventoryClient.returnStock(any())).thenReturn(Mono.error(
                new StockReturnRejectedException(order.getId(), "RESERVATION_NOT_ACTIVE", HttpStatus.CONFLICT)));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .assertNext(response -> assertThat(response.status()).isEqualTo(OrderStatus.CANCELLED))
                .verifyComplete();

        assertThat(registry.counter("order.compensation.failures", "step", "stock_return").count()).isEqualTo(1.0);
    }

    @Test
    void shippedOrderCannotBeCancelled() {
        Order order = TestData.confirmedOrder(TestData.USER_ID);
        order.getItems().getFirst().ship("Delhivery", "DLV4839201776IN", TestData.NOW);
        order.recordStatus(OrderStatus.PARTIALLY_SHIPPED, "shipped", com.shopmcp.order.entity.Actor.system(),
                TestData.NOW);
        store.save(order);

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.USER_ID), order.getId(), null))
                .expectError(InvalidOrderStateException.class)
                .verify();

        verify(paymentClient, never()).refund(anyString(), any());
    }

    @Test
    void anotherUsersOrderIsNotFound() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));

        StepVerifier.create(service.cancelByUser(TestData.user(TestData.OTHER_USER_ID), order.getId(), null))
                .expectError(OrderNotFoundException.class)
                .verify();
    }

    @Test
    void managerCancelsAnotherUsersOrderAndSeesTheFullView() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));

        StepVerifier.create(service.cancel(TestData.staff(Permission.ORDERS_MANAGE.value()), order.getId(),
                        "Fraudulent account use"))
                .assertNext(response -> {
                    assertThat(response.cancellationReason()).isEqualTo(CancellationReason.ADMIN_CANCELLED);
                    assertThat(response.statusHistory().getLast().reason()).isEqualTo("Fraudulent account use");
                    assertThat(response.statusHistory().getLast().changedBy()).isEqualTo(TestData.ADMIN_ID);
                    assertThat(response.statusHistory().getLast().changedByRole()).isEqualTo(ChangedByRole.ADMIN);
                    assertThat(response.userId()).isEqualTo(TestData.USER_ID);
                    assertThat(response.reservationId()).isEqualTo(TestData.RESERVATION_ID);
                })
                .verifyComplete();
    }

    @Test
    void managerMustGiveAReason() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));

        StepVerifier.create(service.cancel(TestData.staff(Permission.ORDERS_MANAGE.value()), order.getId(), null))
                .expectError(ValidationException.class)
                .verify();
        StepVerifier.create(service.cancel(TestData.staff(Permission.ORDERS_MANAGE.value()), order.getId(), "  "))
                .expectError(ValidationException.class)
                .verify();

        assertThat(store.get(order.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        verify(inventoryClient, never()).release(anyString());
    }

    @Test
    void managerReasonMustHaveAtLeastFiveCharacters() {
        Order order = store.save(TestData.pendingOrder(TestData.USER_ID));

        StepVerifier.create(service.cancel(TestData.staff(Permission.ORDERS_MANAGE.value()), order.getId(), "no"))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(ValidationException.class)
                        .hasMessageContaining("at least 5"))
                .verify();

        assertThat(store.get(order.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void managerCancellingAnUnknownOrderIsNotFound() {
        StepVerifier.create(service.cancel(TestData.staff(Permission.ORDERS_MANAGE.value()), Ids.newId(),
                        "Fraudulent account use"))
                .expectError(OrderNotFoundException.class)
                .verify();
    }

    @Test
    void callerWithoutManageCancelsOnlyOwnOrdersWithTheOwnView() {
        Order own = store.save(TestData.pendingOrder(TestData.USER_ID));
        Order foreign = store.save(TestData.pendingOrder(TestData.OTHER_USER_ID));
        CurrentUser reader = new CurrentUser(TestData.USER_ID, "asha@example.com", "Asha Rao",
                Set.of("USER", "SUPPORT_AGENT"), Set.of(Permission.ORDERS_READ.value()));

        StepVerifier.create(service.cancel(reader, foreign.getId(), "Fraudulent account use"))
                .expectError(OrderNotFoundException.class)
                .verify();
        StepVerifier.create(service.cancel(reader, own.getId(), null))
                .assertNext(response -> {
                    assertThat(response.cancellationReason()).isEqualTo(CancellationReason.USER_REQUESTED);
                    assertThat(response.statusHistory().getLast().reason())
                            .isEqualTo(OrderCancellationService.DEFAULT_USER_REASON);
                    assertThat(response.statusHistory().getLast().changedBy()).isNull();
                    assertThat(response.userId()).isNull();
                    assertThat(response.reservationId()).isNull();
                })
                .verifyComplete();
        assertThat(store.get(foreign.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void expiryCancelsAnExpiredUnpaidOrder() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        order.setExpiresAt(TestData.NOW.minus(Duration.ofMinutes(1)));
        store.save(order);

        StepVerifier.create(service.expire(store.get(order.getId())))
                .expectNext(ExpiryOutcome.CANCELLED)
                .verifyComplete();

        Order cancelled = store.get(order.getId());
        assertThat(cancelled.getCancellationReason()).isEqualTo(CancellationReason.PAYMENT_TIMEOUT);
        assertThat(cancelled.getStatusHistory().getLast().changedByRole()).isEqualTo(ChangedByRole.SYSTEM);
    }

    @Test
    void expiryRecoversACapturedPayment() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        order.setExpiresAt(TestData.NOW.minus(Duration.ofMinutes(1)));
        order.setPaymentId(TestData.PAYMENT_ID);
        order.setPaymentStatus(PaymentStatusSnapshot.SUCCEEDED);
        store.save(order);
        when(inventoryClient.commit(TestData.RESERVATION_ID)).thenReturn(Mono.just(
                new ReservationDto(TestData.RESERVATION_ID, order.getId(), "COMMITTED", null, null)));

        StepVerifier.create(service.expire(store.get(order.getId())))
                .expectNext(ExpiryOutcome.RECOVERED_CONFIRMED)
                .verifyComplete();

        assertThat(store.get(order.getId()).getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void expirySkipsWhenTheReservationWasCommitted() {
        Order order = TestData.pendingOrder(TestData.USER_ID);
        order.setExpiresAt(TestData.NOW.minus(Duration.ofMinutes(1)));
        store.save(order);
        when(inventoryClient.release(TestData.RESERVATION_ID))
                .thenReturn(Mono.error(new ReservationNotActiveException(TestData.RESERVATION_ID)));

        StepVerifier.create(service.expire(store.get(order.getId())))
                .expectNext(ExpiryOutcome.SKIPPED_COMMITTED)
                .verifyComplete();

        assertThat(store.get(order.getId()).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    private static PaymentDto refunded() {
        return new PaymentDto(TestData.PAYMENT_ID, null, TestData.USER_ID, new BigDecimal("2647.00"), "INR",
                PaymentMethod.CARD, PaymentStatusSnapshot.REFUNDED, null, null, "MOCK", TestData.NOW);
    }
}
