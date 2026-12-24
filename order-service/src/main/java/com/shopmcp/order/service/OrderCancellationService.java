package com.shopmcp.order.service;

import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.client.dto.RefundRequest;
import com.shopmcp.order.client.dto.ReservationItemDto;
import com.shopmcp.order.client.dto.StockReturnRequest;
import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ReservationNotActiveException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class OrderCancellationService {

    static final String DEFAULT_USER_REASON = "Order cancelled by customer";
    static final String EXPIRY_REASON = "Payment window expired";
    static final String STOCK_RETURN_STEP = "stock_return";
    static final String RESTORE_ITEMS_STEP = "restore_items";
    private static final String REASON_FIELD = "reason";
    private static final int MIN_MANAGED_REASON_LENGTH = 5;
    private static final String REASON_REQUIRED = "must not be blank";
    private static final String REASON_TOO_SHORT = "size must be at least " + MIN_MANAGED_REASON_LENGTH;
    private static final String PAYMENT_IN_PROGRESS = "A payment for this order is in progress.";
    private static final String PAYMENT_BEING_FINALISED = "The payment is being finalised, try again shortly.";
    private static final String PAYMENT_WON_RACE = "The order was paid while it was being cancelled.";
    private static final String CONCURRENT_CHANGE = "The order changed while it was being cancelled.";
    private static final Logger log = LoggerFactory.getLogger(OrderCancellationService.class);

    private final OrderRepository orderRepository;
    private final InventoryClient inventoryClient;
    private final PaymentClient paymentClient;
    private final PaymentOrchestrationService paymentOrchestration;
    private final OrderStateMachine stateMachine;
    private final OrderNotifier notifier;
    private final OrderMapper orderMapper;
    private final OrderMetrics metrics;
    private final Clock clock;

    public OrderCancellationService(OrderRepository orderRepository, InventoryClient inventoryClient,
                                    PaymentClient paymentClient, PaymentOrchestrationService paymentOrchestration,
                                    OrderStateMachine stateMachine, OrderNotifier notifier, OrderMapper orderMapper,
                                    OrderMetrics metrics, Clock clock) {
        this.orderRepository = orderRepository;
        this.inventoryClient = inventoryClient;
        this.paymentClient = paymentClient;
        this.paymentOrchestration = paymentOrchestration;
        this.stateMachine = stateMachine;
        this.notifier = notifier;
        this.orderMapper = orderMapper;
        this.metrics = metrics;
        this.clock = clock;
    }

    public Mono<OrderResponse> cancel(CurrentUser caller, String orderId, String reason) {
        if (caller.hasPermission(Permission.ORDERS_MANAGE)) {
            return cancelAny(caller, orderId, reason);
        }
        return cancelByUser(caller, orderId, reason);
    }

    public Mono<OrderResponse> cancelByUser(CurrentUser user, String orderId, String reason) {
        String historyReason = reason == null || reason.isBlank() ? DEFAULT_USER_REASON : reason;
        CancelCommand command = new CancelCommand(CancellationReason.USER_REQUESTED, historyReason,
                Actor.user(user.userId()));
        return orderRepository.findById(orderId)
                .filter(order -> order.getUserId().equals(user.userId()))
                .switchIfEmpty(Mono.error(() -> new OrderNotFoundException(orderId)))
                .flatMap(order -> applyCancellation(order, command))
                .map(orderMapper::toResponse);
    }

    public Mono<OrderResponse> cancelAny(CurrentUser manager, String orderId, String reason) {
        return Mono.defer(() -> {
            String historyReason = requireManagedReason(reason);
            CancelCommand command = new CancelCommand(CancellationReason.ADMIN_CANCELLED, historyReason,
                    Actor.admin(manager.userId()));
            return orderRepository.findById(orderId)
                    .switchIfEmpty(Mono.error(() -> new OrderNotFoundException(orderId)))
                    .flatMap(order -> applyCancellation(order, command))
                    .map(orderMapper::toFullResponse);
        });
    }

    public Mono<ExpiryOutcome> expire(Order order) {
        if (order.hasCapturedPayment()) {
            return paymentOrchestration.settleCapturedPayment(order, Actor.system(), null, EXPIRY_REASON)
                    .map(settled -> settled.getStatus() == OrderStatus.CONFIRMED
                            ? ExpiryOutcome.RECOVERED_CONFIRMED
                            : ExpiryOutcome.RECOVERED_REFUNDED)
                    .onErrorResume(OrderCancellationService::isDownstreamFailure,
                            error -> Mono.just(ExpiryOutcome.SKIPPED_UNAVAILABLE))
                    .onErrorResume(InvalidOrderStateException.class,
                            error -> Mono.just(ExpiryOutcome.SKIPPED_LOST_RACE));
        }
        return release(order)
                .then(Mono.defer(() -> orderRepository.update(order.getId(), current -> {
                    Instant now = clock.instant();
                    if (!isExpirable(current, now)) {
                        throw new InvalidOrderStateException(current.getStatus(), CONCURRENT_CHANGE);
                    }
                    current.cancel(CancellationReason.PAYMENT_TIMEOUT, EXPIRY_REASON, Actor.system(), now);
                })))
                .doOnNext(cancelled -> notifier.orderCancelled(cancelled, false))
                .thenReturn(ExpiryOutcome.CANCELLED)
                .onErrorResume(ReservationNotActiveException.class,
                        error -> Mono.just(ExpiryOutcome.SKIPPED_COMMITTED))
                .onErrorResume(OrderCancellationService::isDownstreamFailure,
                        error -> Mono.just(ExpiryOutcome.SKIPPED_UNAVAILABLE))
                .onErrorResume(InvalidOrderStateException.class,
                        error -> Mono.just(ExpiryOutcome.SKIPPED_LOST_RACE));
    }

    private Mono<Order> applyCancellation(Order order, CancelCommand command) {
        if (stateMachine.isUnpaidCancellable(order.getStatus())) {
            return cancelUnpaid(order, command);
        }
        if (order.getStatus() == OrderStatus.CONFIRMED && !order.hasShippedItems()) {
            return cancelConfirmed(order, command);
        }
        return Mono.error(new InvalidOrderStateException(order.getStatus(),
                "An order in status " + order.getStatus() + " cannot be cancelled."));
    }

    private Mono<Order> cancelUnpaid(Order order, CancelCommand command) {
        Instant now = clock.instant();
        if (order.isPaymentLocked(now)) {
            return Mono.error(new InvalidOrderStateException(order.getStatus(), PAYMENT_IN_PROGRESS));
        }
        if (order.hasCapturedPayment()) {
            return Mono.error(new InvalidOrderStateException(order.getStatus(), PAYMENT_BEING_FINALISED));
        }
        return release(order)
                .then(Mono.defer(() -> orderRepository.update(order.getId(), current -> {
                    Instant changedAt = clock.instant();
                    if (!isUnpaidAndFree(current, changedAt)) {
                        throw new InvalidOrderStateException(current.getStatus(), CONCURRENT_CHANGE);
                    }
                    current.cancel(command.reason(), command.historyReason(), command.actor(), changedAt);
                })))
                .onErrorResume(ReservationNotActiveException.class, error -> orderRepository.findById(order.getId())
                        .defaultIfEmpty(order)
                        .flatMap(current -> Mono.error(new InvalidOrderStateException(current.getStatus(),
                                PAYMENT_WON_RACE))))
                .doOnNext(cancelled -> notifier.orderCancelled(cancelled, false));
    }

    private Mono<Order> cancelConfirmed(Order order, CancelCommand command) {
        return orderRepository.update(order.getId(), current -> {
                    if (current.getStatus() != OrderStatus.CONFIRMED || current.hasShippedItems()) {
                        throw new InvalidOrderStateException(current.getStatus(), CONCURRENT_CHANGE);
                    }
                    current.cancelPendingItems(clock.instant());
                })
                .flatMap(locked -> refund(locked, command)
                        .then(Mono.defer(() -> returnStock(locked)))
                        .then(Mono.defer(() -> orderRepository.update(locked.getId(), current -> {
                            stateMachine.requireTransition(current, OrderStatus.CANCELLED);
                            current.cancel(command.reason(), command.historyReason(), command.actor(),
                                    clock.instant());
                            current.setPaymentStatus(PaymentStatusSnapshot.REFUNDED);
                        }))))
                .doOnNext(cancelled -> notifier.orderCancelled(cancelled, true));
    }

    private Mono<Void> refund(Order order, CancelCommand command) {
        RefundRequest request = new RefundRequest(order.getTotalAmount(), command.historyReason(),
                PaymentOrchestrationService.refundKey(order.getId()));
        return paymentClient.refund(order.getPaymentId(), request)
                .then()
                .onErrorResume(error -> restorePendingItems(order.getId()).then(Mono.error(error)));
    }

    private Mono<Void> restorePendingItems(String orderId) {
        return orderRepository.update(orderId, current -> {
                    if (current.getStatus() == OrderStatus.CONFIRMED) {
                        current.restoreCancelledItems(clock.instant());
                    }
                })
                .then()
                .onErrorResume(error -> {
                    log.atError().setMessage("Could not restore order items after a failed refund")
                            .addKeyValue("orderId", orderId)
                            .setCause(error)
                            .log();
                    metrics.compensationFailed(RESTORE_ITEMS_STEP);
                    return Mono.empty();
                });
    }

    private Mono<Void> returnStock(Order order) {
        List<ReservationItemDto> items = order.getItems().stream()
                .map(item -> new ReservationItemDto(item.getProductId(), item.getQuantity()))
                .toList();
        return inventoryClient.returnStock(new StockReturnRequest(order.getId(), null, items))
                .then()
                .onErrorResume(error -> {
                    log.atError().setMessage("Stock return failed after refund")
                            .addKeyValue("orderId", order.getId())
                            .addKeyValue("error", error.getMessage())
                            .log();
                    metrics.compensationFailed(STOCK_RETURN_STEP);
                    return Mono.empty();
                });
    }

    private Mono<Void> release(Order order) {
        return order.getReservationId() == null ? Mono.empty() : inventoryClient.release(order.getReservationId());
    }

    private boolean isUnpaidAndFree(Order order, Instant now) {
        return stateMachine.isUnpaidCancellable(order.getStatus())
                && !order.isPaymentLocked(now)
                && !order.hasCapturedPayment();
    }

    private boolean isExpirable(Order order, Instant now) {
        return isUnpaidAndFree(order, now) && order.isExpired(now);
    }

    private static String requireManagedReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ValidationException(REASON_FIELD, REASON_REQUIRED, reason);
        }
        String trimmed = reason.trim();
        if (trimmed.length() < MIN_MANAGED_REASON_LENGTH) {
            throw new ValidationException(REASON_FIELD, REASON_TOO_SHORT, reason);
        }
        return trimmed;
    }

    private static boolean isDownstreamFailure(Throwable error) {
        return error instanceof DownstreamUnavailableException || error instanceof DownstreamTimeoutException;
    }

    private record CancelCommand(CancellationReason reason, String historyReason, Actor actor) {
    }
}
