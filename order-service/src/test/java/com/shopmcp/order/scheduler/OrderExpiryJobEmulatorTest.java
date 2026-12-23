package com.shopmcp.order.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.client.dto.ReservationDto;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.FulfilmentDocumentMapper;
import com.shopmcp.order.repository.OrderDocumentMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.service.OrderCancellationService;
import com.shopmcp.order.service.OrderMetrics;
import com.shopmcp.order.service.OrderNotifier;
import com.shopmcp.order.service.OrderStateMachine;
import com.shopmcp.order.service.PaymentDetailsPolicy;
import com.shopmcp.order.service.PaymentOrchestrationService;
import com.shopmcp.order.support.EmulatorFirestore;
import com.shopmcp.order.support.IdempotencyStubs;
import com.shopmcp.order.support.TestData;
import com.shopmcp.order.util.Ids;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.HOST_VARIABLE, matches = ".+")
class OrderExpiryJobEmulatorTest {

    private Firestore firestore;
    private OrderRepository repository;

    private final InventoryClient inventoryClient = mock(InventoryClient.class);
    private final PaymentClient paymentClient = mock(PaymentClient.class);
    private final NotificationClient notificationClient = mock(NotificationClient.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private Instant now;
    private OrderExpiryJob job;

    @BeforeEach
    void setUp() {
        firestore = EmulatorFirestore.create();
        repository = new OrderRepository(firestore, new OrderDocumentMapper(), new FulfilmentDocumentMapper());
        now = TestData.NOW.plus(Duration.ofHours(1));
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        when(inventoryClient.release(anyString())).thenReturn(Mono.empty());
        OrderStateMachine stateMachine = new OrderStateMachine();
        OrderNotifier notifier = new OrderNotifier(notificationClient);
        OrderMetrics metrics = new OrderMetrics(registry);
        PaymentOrchestrationService payments = new PaymentOrchestrationService(new IdempotencyStubs().service(),
                repository, paymentClient, inventoryClient, stateMachine, notifier, new OrderMapper(),
                new PaymentDetailsPolicy(), TestData.orderProperties(), clock);
        OrderCancellationService cancellations = new OrderCancellationService(repository, inventoryClient,
                paymentClient, payments, stateMachine, notifier, new OrderMapper(), metrics, clock);
        job = new OrderExpiryJob(repository, cancellations, metrics, TestData.orderProperties(), clock);
    }

    @Test
    void cancelsExpiredOrdersAndLeavesTheRest() {
        Order expired = insert(order(now.minus(Duration.ofMinutes(5)), OrderStatus.PENDING_PAYMENT));
        Order failed = insert(order(now.minus(Duration.ofMinutes(2)), OrderStatus.PAYMENT_FAILED));
        Order fresh = insert(order(now.plus(Duration.ofMinutes(5)), OrderStatus.PENDING_PAYMENT));
        Order locked = order(now.minus(Duration.ofMinutes(1)), OrderStatus.PENDING_PAYMENT);
        locked.setPaymentLockUntil(now.plusSeconds(20));
        insert(locked);

        StepVerifier.create(job.processBatch(now)).expectNext(2L).verifyComplete();

        assertThat(stored(expired).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stored(expired).getCancellationReason()).isEqualTo(CancellationReason.PAYMENT_TIMEOUT);
        assertThat(stored(failed).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(stored(fresh).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(stored(locked).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(registry.counter("order.expiry.job.processed", "outcome", "cancelled").count()).isEqualTo(2.0);
    }

    @Test
    void capturedPaymentIsConfirmedInsteadOfCancelled() {
        Order captured = order(now.minus(Duration.ofMinutes(1)), OrderStatus.PENDING_PAYMENT);
        captured.setPaymentId(TestData.PAYMENT_ID);
        captured.setPaymentStatus(PaymentStatusSnapshot.SUCCEEDED);
        insert(captured);
        when(inventoryClient.commit(TestData.RESERVATION_ID)).thenReturn(Mono.just(
                new ReservationDto(TestData.RESERVATION_ID, captured.getId(), "COMMITTED", null, null)));

        StepVerifier.create(job.processBatch(now)).expectNext(1L).verifyComplete();

        assertThat(stored(captured).getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        verify(inventoryClient, never()).release(anyString());
    }

    @Test
    void inventoryOutageSkipsTheOrderForTheNextRun() {
        Order expired = insert(order(now.minus(Duration.ofMinutes(5)), OrderStatus.PENDING_PAYMENT));
        when(inventoryClient.release(anyString())).thenReturn(Mono.error(
                new DownstreamUnavailableException("inventory-service", new IllegalStateException())));

        StepVerifier.create(job.processBatch(now)).expectNext(1L).verifyComplete();

        assertThat(stored(expired).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(registry.counter("order.expiry.job.processed", "outcome", "skipped_unavailable").count())
                .isEqualTo(1.0);
    }

    @AfterEach
    void close() throws Exception {
        firestore.close();
    }

    private Order order(Instant expiresAt, OrderStatus status) {
        Order order = TestData.pendingOrder(Ids.newId());
        order.setStatus(status);
        order.setExpiresAt(expiresAt);
        return order;
    }

    private Order insert(Order order) {
        StepVerifier.create(repository.insert(order)).expectNextCount(1).verifyComplete();
        return order;
    }

    private Order stored(Order order) {
        AtomicReference<Order> stored = new AtomicReference<>();
        StepVerifier.create(repository.findById(order.getId())).consumeNextWith(stored::set).verifyComplete();
        return stored.get();
    }
}
