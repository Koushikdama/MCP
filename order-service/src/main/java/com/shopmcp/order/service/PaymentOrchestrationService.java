package com.shopmcp.order.service;

import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.client.dto.ChargeRequest;
import com.shopmcp.order.client.dto.PaymentDto;
import com.shopmcp.order.client.dto.RefundRequest;
import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.dto.request.PayOrderRequest;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.IdempotencyScope;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderExpiredException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.PaymentDeclinedException;
import com.shopmcp.order.exception.ReservationNotActiveException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class PaymentOrchestrationService {

    static final String EXPIRED_RESERVATION_REASON = "Reservation expired before payment completed";
    private static final String PAY_PATH_PREFIX = "/api/orders/";
    private static final String PAY_PATH_SUFFIX = "/pay";
    private static final String PAYMENT_KEY_PREFIX = "pay:";
    private static final String REFUND_KEY_PREFIX = "refund:";
    private static final String KEY_SEPARATOR = ":";
    private static final String SUCCEEDED_REASON = "Payment SUCCEEDED";
    private static final String DECLINED_REASON = "Payment declined: ";
    private static final String DEFAULT_DECLINE_DETAIL = "The payment was declined.";
    private static final DateTimeFormatter DEADLINE = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);
    private static final Logger log = LoggerFactory.getLogger(PaymentOrchestrationService.class);

    private final IdempotencyService idempotency;
    private final OrderRepository orderRepository;
    private final PaymentClient paymentClient;
    private final InventoryClient inventoryClient;
    private final OrderStateMachine stateMachine;
    private final OrderNotifier notifier;
    private final OrderMapper orderMapper;
    private final PaymentDetailsPolicy paymentDetailsPolicy;
    private final OrderProperties properties;
    private final Clock clock;

    public PaymentOrchestrationService(IdempotencyService idempotency, OrderRepository orderRepository,
                                       PaymentClient paymentClient, InventoryClient inventoryClient,
                                       OrderStateMachine stateMachine, OrderNotifier notifier,
                                       OrderMapper orderMapper, PaymentDetailsPolicy paymentDetailsPolicy,
                                       OrderProperties properties, Clock clock) {
        this.idempotency = idempotency;
        this.orderRepository = orderRepository;
        this.paymentClient = paymentClient;
        this.inventoryClient = inventoryClient;
        this.stateMachine = stateMachine;
        this.notifier = notifier;
        this.orderMapper = orderMapper;
        this.paymentDetailsPolicy = paymentDetailsPolicy;
        this.properties = properties;
        this.clock = clock;
    }

    public static String payPath(String orderId) {
        return PAY_PATH_PREFIX + orderId + PAY_PATH_SUFFIX;
    }

    public static String paymentKey(String orderId, String idempotencyKey) {
        return PAYMENT_KEY_PREFIX + orderId + KEY_SEPARATOR + idempotencyKey;
    }

    public static String refundKey(String orderId) {
        return REFUND_KEY_PREFIX + orderId;
    }

    public Mono<IdempotentResult> pay(CurrentUser user, String orderId, String idempotencyKey,
                                      PayOrderRequest request) {
        return Mono.defer(() -> {
            paymentDetailsPolicy.validate(request);
            IdempotentRequest idempotentRequest = new IdempotentRequest(user.userId(), IdempotencyScope.PAY,
                    idempotencyKey, payPath(orderId), request);
            return idempotency.execute(idempotentRequest, () -> payOrder(user, orderId, idempotencyKey, request)
                    .map(order -> IdempotentResult.ok(orderMapper.toResponse(order), orderId)));
        });
    }

    public Mono<Order> settleCapturedPayment(Order order, Actor actor, String providerReference,
                                             String refundReason) {
        return inventoryClient.commit(order.getReservationId())
                .then(Mono.defer(() -> confirm(order.getId(), actor, providerReference)))
                .onErrorResume(ReservationNotActiveException.class,
                        error -> refundAndCancel(order, actor, refundReason));
    }

    private Mono<Order> payOrder(CurrentUser user, String orderId, String idempotencyKey, PayOrderRequest request) {
        Instant now = clock.instant();
        return orderRepository.findById(orderId)
                .filter(order -> order.getUserId().equals(user.userId()))
                .switchIfEmpty(Mono.error(() -> new OrderNotFoundException(orderId)))
                .map(order -> requirePayable(order, now))
                .flatMap(order -> acquireLease(orderId, user.userId(), now))
                .flatMap(order -> collect(order, Actor.user(user.userId()), idempotencyKey, request)
                        .onErrorResume(error -> releaseLease(orderId).then(Mono.error(error))));
    }

    private Order requirePayable(Order order, Instant now) {
        if (!stateMachine.isPayable(order.getStatus())) {
            throw new InvalidOrderStateException(order.getStatus(),
                    "An order in status " + order.getStatus() + " cannot be paid.");
        }
        if (order.isExpired(now) && !order.hasCapturedPayment()) {
            throw OrderExpiredException.beforePayment(order.getExpiresAt());
        }
        return order;
    }

    private Mono<Order> acquireLease(String orderId, String userId, Instant now) {
        return orderRepository.update(orderId, order -> {
            if (!order.getUserId().equals(userId)) {
                throw new OrderNotFoundException(orderId);
            }
            if (!stateMachine.isPayable(order.getStatus())) {
                throw new InvalidOrderStateException(order.getStatus(),
                        "An order in status " + order.getStatus() + " cannot be paid.");
            }
            if (order.isPaymentLocked(now)) {
                throw new InvalidOrderStateException(order.getStatus(),
                        "A payment for this order is already in progress.");
            }
            order.setPaymentLockUntil(now.plus(properties.paymentLockLease()));
            order.setUpdatedAt(now);
        });
    }

    private Mono<Order> collect(Order order, Actor actor, String idempotencyKey, PayOrderRequest request) {
        Mono<PaymentDto> payment = order.hasCapturedPayment() && order.getPaymentId() != null
                ? Mono.just(capturedPayment(order))
                : paymentClient.charge(new ChargeRequest(order.getId(), actor.id(), order.getTotalAmount(),
                        order.getCurrency(), request.method(), request.cardToken(), request.upiId(),
                        paymentKey(order.getId(), idempotencyKey)));
        return payment.flatMap(result -> switch (result.status()) {
            case SUCCEEDED -> onSucceeded(order, result, actor);
            case FAILED -> onFailed(order, result, actor);
            case REFUNDED -> Mono.error(new InvalidOrderStateException(order.getStatus(),
                    "The payment for this order has already been refunded."));
        });
    }

    private PaymentDto capturedPayment(Order order) {
        return new PaymentDto(order.getPaymentId(), order.getId(), order.getUserId(), order.getTotalAmount(),
                order.getCurrency(), null, PaymentStatusSnapshot.SUCCEEDED, null, null, null, null);
    }

    private Mono<Order> onSucceeded(Order order, PaymentDto payment, Actor actor) {
        return orderRepository.update(order.getId(), current -> {
                    current.setPaymentId(payment.id());
                    current.setPaymentStatus(PaymentStatusSnapshot.SUCCEEDED);
                    current.setUpdatedAt(clock.instant());
                })
                .flatMap(captured -> settleCapturedPayment(captured, actor, payment.providerReference(),
                        EXPIRED_RESERVATION_REASON))
                .flatMap(settled -> settled.getStatus() == OrderStatus.CANCELLED
                        ? Mono.<Order>error(OrderExpiredException.afterRefund(settled.getExpiresAt()))
                        : Mono.just(settled));
    }

    private Mono<Order> confirm(String orderId, Actor actor, String providerReference) {
        String reason = providerReference == null ? SUCCEEDED_REASON
                : SUCCEEDED_REASON + " (" + providerReference + ")";
        return orderRepository.update(orderId, order -> {
                    stateMachine.requireTransition(order, OrderStatus.CONFIRMED);
                    Instant now = clock.instant();
                    order.setConfirmedAt(now);
                    order.setPaymentLockUntil(null);
                    order.recordStatus(OrderStatus.CONFIRMED, reason, actor, now);
                })
                .doOnNext(notifier::orderConfirmed);
    }

    private Mono<Order> refundAndCancel(Order order, Actor actor, String reason) {
        RefundRequest refund = new RefundRequest(order.getTotalAmount(), reason, refundKey(order.getId()));
        return paymentClient.refund(order.getPaymentId(), refund)
                .then(Mono.defer(() -> orderRepository.update(order.getId(), current -> {
                    stateMachine.requireTransition(current, OrderStatus.CANCELLED);
                    current.cancel(CancellationReason.PAYMENT_TIMEOUT, reason, actor, clock.instant());
                    current.setPaymentStatus(PaymentStatusSnapshot.REFUNDED);
                })))
                .doOnNext(cancelled -> notifier.orderCancelled(cancelled, false));
    }

    private Mono<Order> onFailed(Order order, PaymentDto payment, Actor actor) {
        String failureCode = payment.failureCode();
        return orderRepository.update(order.getId(), current -> {
                    stateMachine.requireTransition(current, OrderStatus.PAYMENT_FAILED);
                    Instant now = clock.instant();
                    current.setPaymentId(payment.id());
                    current.setPaymentStatus(PaymentStatusSnapshot.FAILED);
                    current.setPaymentLockUntil(null);
                    current.recordStatus(OrderStatus.PAYMENT_FAILED, DECLINED_REASON + failureCode, actor, now);
                })
                .doOnNext(failed -> notifier.paymentFailed(failed, failureCode))
                .flatMap(failed -> Mono.error(new PaymentDeclinedException(payment.id(), failureCode,
                        payment.failureReason(), declineDetail(payment, failed))));
    }

    private static String declineDetail(PaymentDto payment, Order order) {
        String reason = payment.failureReason() == null ? DEFAULT_DECLINE_DETAIL : payment.failureReason();
        return reason + " Try another card or UPI before " + DEADLINE.format(order.getExpiresAt()) + " UTC.";
    }

    private Mono<Void> releaseLease(String orderId) {
        return orderRepository.update(orderId, order -> order.setPaymentLockUntil(null))
                .then()
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Could not release payment lease")
                            .addKeyValue("orderId", orderId)
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                });
    }
}
