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
import com.shopmcp.order.dto.request.PayOrderRequest;
import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentMethod;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.InvalidPaymentDetailsException;
import com.shopmcp.order.exception.OrderExpiredException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.PaymentDeclinedException;
import com.shopmcp.order.exception.ReservationNotActiveException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.support.IdempotencyStubs;
import com.shopmcp.order.support.OrderStore;
import com.shopmcp.order.support.TestData;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class PaymentOrchestrationServiceTest {

    private static final PayOrderRequest CARD = new PayOrderRequest(PaymentMethod.CARD, "tok_visa", null);
    private static final PayOrderRequest DECLINED_CARD = new PayOrderRequest(PaymentMethod.CARD, "tok_fail", null);
    private static final PayOrderRequest UPI = new PayOrderRequest(PaymentMethod.UPI, null, "asha.rao@okicici");
    private static final String FIRST_KEY = "2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c";
    private static final String SECOND_KEY = "3e0a7c4b-5d6f-4a81-9c2d-9e0f1a2b3c4d";

    private final PaymentClient paymentClient = mock(PaymentClient.class);
    private final InventoryClient inventoryClient = mock(InventoryClient.class);
    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private final OrderStore store = new OrderStore();
    private final IdempotencyStubs idempotency = new IdempotencyStubs();
    private PaymentOrchestrationService service;
    private Order order;

    @BeforeEach
    void setUp() {
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(inventoryClient.commit(TestData.RESERVATION_ID)).thenReturn(Mono.just(
                new ReservationDto(TestData.RESERVATION_ID, null, "COMMITTED", null, null)));
        service = new PaymentOrchestrationService(idempotency.service(), store.repository(), paymentClient,
                inventoryClient, new OrderStateMachine(), new OrderNotifier(notificationClient), new OrderMapper(),
                new PaymentDetailsPolicy(), TestData.orderProperties(), TestData.CLOCK);
        order = store.save(TestData.pendingOrder(TestData.USER_ID));
    }

    @Test
    void successfulPaymentCommitsStockAndConfirms() {
        when(paymentClient.charge(any())).thenReturn(Mono.just(payment("p-1", PaymentStatusSnapshot.SUCCEEDED)));

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, CARD))
                .assertNext(result -> {
                    assertThat(result.status()).isEqualTo(200);
                    OrderResponse body = (OrderResponse) result.body();
                    assertThat(body.status()).isEqualTo(OrderStatus.CONFIRMED);
                    assertThat(body.payment().paymentId()).isEqualTo("p-1");
                    assertThat(body.payment().status()).isEqualTo(PaymentStatusSnapshot.SUCCEEDED);
                    assertThat(body.statusHistory().getLast().reason()).isEqualTo("Payment SUCCEEDED (MOCK-8F3K2L)");
                })
                .verifyComplete();

        Order confirmed = store.get(order.getId());
        assertThat(confirmed.getConfirmedAt()).isEqualTo(TestData.NOW);
        assertThat(confirmed.getPaymentLockUntil()).isNull();
        verify(paymentClient).charge(argThat(request -> request.idempotencyKey()
                .equals("pay:" + order.getId() + ":" + FIRST_KEY)
                && request.amount().compareTo(new BigDecimal("2647.00")) == 0
                && request.userId().equals(TestData.USER_ID)));
        verify(inventoryClient).commit(TestData.RESERVATION_ID);
        verify(notificationClient).send(argThat(notification -> "ORDER_CONFIRMED".equals(notification.type())));
        verify(notificationClient, times(2)).send(argThat(notification ->
                "NEW_ORDER_FOR_VENDOR".equals(notification.type()) && "VENDOR".equals(notification.recipientType())));
        assertThat(idempotency.records().values()).singleElement()
                .satisfies(record -> assertThat(record.responseStatus()).isEqualTo(200));
    }

    @Test
    void declineIsStoredAndANewKeyCanRetry() {
        when(paymentClient.charge(argThat(request -> request != null
                && request.idempotencyKey().endsWith(FIRST_KEY))))
                .thenReturn(Mono.just(declined("p-fail")));
        when(paymentClient.charge(argThat(request -> request != null
                && request.idempotencyKey().endsWith(SECOND_KEY))))
                .thenReturn(Mono.just(payment("p-ok", PaymentStatusSnapshot.SUCCEEDED)));

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, DECLINED_CARD))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(PaymentDeclinedException.class);
                    assertThat(((PaymentDeclinedException) error).getProperties())
                            .containsEntry("paymentId", "p-fail")
                            .containsEntry("failureCode", "CARD_DECLINED");
                })
                .verify();
        Order failed = store.get(order.getId());
        assertThat(failed.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        assertThat(failed.getPaymentStatus()).isEqualTo(PaymentStatusSnapshot.FAILED);
        assertThat(failed.getPaymentLockUntil()).isNull();
        assertThat(failed.getStatusHistory().getLast().reason()).isEqualTo("Payment declined: CARD_DECLINED");

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, DECLINED_CARD))
                .assertNext(result -> {
                    assertThat(result.replayed()).isTrue();
                    assertThat(result.status()).isEqualTo(402);
                    assertThat(result.isProblem()).isTrue();
                    assertThat(result.body().toString()).contains("PAYMENT_DECLINED");
                })
                .verifyComplete();

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), SECOND_KEY, UPI))
                .assertNext(result -> assertThat(((OrderResponse) result.body()).status())
                        .isEqualTo(OrderStatus.CONFIRMED))
                .verifyComplete();
        assertThat(store.get(order.getId()).getPaymentId()).isEqualTo("p-ok");
        verify(paymentClient, times(2)).charge(any());
    }

    @Test
    void expiredOrderIsRejectedBeforeCharging() {
        Order expired = TestData.pendingOrder(TestData.USER_ID);
        expired.setExpiresAt(TestData.NOW.minus(Duration.ofMinutes(1)));
        store.save(expired);

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), expired.getId(), FIRST_KEY, CARD))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(OrderExpiredException.class)
                        .extracting(exception -> ((OrderExpiredException) exception).isFinal()).isEqualTo(false))
                .verify();

        verify(paymentClient, never()).charge(any());
        assertThat(idempotency.records()).isEmpty();
    }

    @Test
    void doublePayWithTheSameKeyChargesOnce() {
        when(paymentClient.charge(any())).thenReturn(Mono.just(payment("p-1", PaymentStatusSnapshot.SUCCEEDED)));

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, CARD))
                .assertNext(result -> assertThat(result.replayed()).isFalse())
                .verifyComplete();
        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, CARD))
                .assertNext(result -> {
                    assertThat(result.replayed()).isTrue();
                    assertThat(result.status()).isEqualTo(200);
                    assertThat(result.body().toString()).contains("CONFIRMED");
                })
                .verifyComplete();

        verify(paymentClient, times(1)).charge(any());
    }

    @Test
    void reservationExpiredDuringPaymentRefundsAndCancels() {
        when(paymentClient.charge(any())).thenReturn(Mono.just(payment("p-1", PaymentStatusSnapshot.SUCCEEDED)));
        when(inventoryClient.commit(TestData.RESERVATION_ID))
                .thenReturn(Mono.error(new ReservationNotActiveException(TestData.RESERVATION_ID)));
        when(paymentClient.refund(eq("p-1"), any())).thenReturn(Mono.just(payment("p-1",
                PaymentStatusSnapshot.REFUNDED)));

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, CARD))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOf(OrderExpiredException.class)
                        .extracting(exception -> ((OrderExpiredException) exception).isFinal()).isEqualTo(true))
                .verify();

        Order cancelled = store.get(order.getId());
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.getCancellationReason()).isEqualTo(CancellationReason.PAYMENT_TIMEOUT);
        assertThat(cancelled.getPaymentStatus()).isEqualTo(PaymentStatusSnapshot.REFUNDED);
        verify(paymentClient).refund(eq("p-1"), argThat(request -> request.idempotencyKey()
                .equals("refund:" + order.getId())));
        assertThat(idempotency.records().values()).singleElement()
                .satisfies(record -> assertThat(record.responseStatus()).isEqualTo(409));
    }

    @Test
    void paymentTimeoutLeavesTheOrderUnchangedAndDoesNotStoreTheOutcome() {
        when(paymentClient.charge(any())).thenReturn(Mono.error(
                new DownstreamTimeoutException("payment-service", new TimeoutException())));

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, CARD))
                .expectError(DownstreamTimeoutException.class)
                .verify();

        Order unchanged = store.get(order.getId());
        assertThat(unchanged.getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(unchanged.getPaymentLockUntil()).isNull();
        assertThat(idempotency.records()).isEmpty();
    }

    @Test
    void capturedPaymentIsCommittedWithoutChargingAgain() {
        Order captured = TestData.pendingOrder(TestData.USER_ID);
        captured.setPaymentId("p-earlier");
        captured.setPaymentStatus(PaymentStatusSnapshot.SUCCEEDED);
        captured.setExpiresAt(TestData.NOW.minus(Duration.ofMinutes(1)));
        store.save(captured);

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), captured.getId(), SECOND_KEY, CARD))
                .assertNext(result -> assertThat(((OrderResponse) result.body()).status())
                        .isEqualTo(OrderStatus.CONFIRMED))
                .verifyComplete();

        verify(paymentClient, never()).charge(any());
    }

    @Test
    void invalidPaymentDetailsAreRejectedBeforeClaiming() {
        PayOrderRequest missingToken = new PayOrderRequest(PaymentMethod.CARD, null, null);

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), order.getId(), FIRST_KEY, missingToken))
                .expectError(InvalidPaymentDetailsException.class)
                .verify();

        verify(idempotency.repository(), never()).claim(any(), any(), any());
    }

    @Test
    void heldLeaseRejectsAConcurrentPayment() {
        Order locked = TestData.pendingOrder(TestData.USER_ID);
        locked.setPaymentLockUntil(TestData.NOW.plusSeconds(10));
        store.save(locked);

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), locked.getId(), FIRST_KEY, CARD))
                .expectError(InvalidOrderStateException.class)
                .verify();

        verify(paymentClient, never()).charge(any());
        assertThat(store.get(locked.getId()).getPaymentLockUntil()).isEqualTo(TestData.NOW.plusSeconds(10));
    }

    @Test
    void confirmedOrderCannotBePaidAgain() {
        Order confirmed = store.save(TestData.confirmedOrder(TestData.USER_ID));

        StepVerifier.create(service.pay(TestData.user(TestData.USER_ID), confirmed.getId(), FIRST_KEY, CARD))
                .expectError(InvalidOrderStateException.class)
                .verify();
    }

    @Test
    void anotherUsersOrderIsNotFound() {
        StepVerifier.create(service.pay(TestData.user(TestData.OTHER_USER_ID), order.getId(), FIRST_KEY, CARD))
                .expectError(OrderNotFoundException.class)
                .verify();

        verify(paymentClient, never()).charge(any());
        verify(inventoryClient, never()).commit(anyString());
    }

    private PaymentDto payment(String id, PaymentStatusSnapshot status) {
        return new PaymentDto(id, order.getId(), TestData.USER_ID, new BigDecimal("2647.00"), "INR",
                PaymentMethod.CARD, status, null, null, "MOCK-8F3K2L", TestData.NOW);
    }

    private PaymentDto declined(String id) {
        return new PaymentDto(id, order.getId(), TestData.USER_ID, new BigDecimal("2647.00"), "INR",
                PaymentMethod.CARD, PaymentStatusSnapshot.FAILED, "CARD_DECLINED", "Your card was declined.", null,
                TestData.NOW);
    }
}
