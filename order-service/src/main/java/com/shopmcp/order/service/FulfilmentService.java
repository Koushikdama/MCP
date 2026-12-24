package com.shopmcp.order.service;

import com.shopmcp.order.dto.request.ShipItemRequest;
import com.shopmcp.order.dto.response.DeliveryStatusResponse;
import com.shopmcp.order.dto.response.FulfilmentResponse;
import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.FulfilmentNotFoundException;
import com.shopmcp.order.exception.InvalidOrderStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.FulfilmentMapper;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.FulfilmentRepository;
import com.shopmcp.order.repository.FulfilmentSearchCriteria;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.web.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class FulfilmentService {

    private static final String DELIVERED_REASON = "Order delivered";
    private static final String VENDOR_ID = "vendorId";
    private static final String READ_ALL_REQUIRED = "filter requires the " + Permission.ORDERS_READ.value()
            + " permission";

    private final OrderRepository orderRepository;
    private final FulfilmentRepository fulfilmentRepository;
    private final StoreContextService storeContextService;
    private final OrderStateMachine stateMachine;
    private final EarningCalculator earningCalculator;
    private final OrderNotifier notifier;
    private final OrderMapper orderMapper;
    private final FulfilmentMapper fulfilmentMapper;
    private final Clock clock;

    public FulfilmentService(OrderRepository orderRepository, FulfilmentRepository fulfilmentRepository,
                             StoreContextService storeContextService, OrderStateMachine stateMachine,
                             EarningCalculator earningCalculator, OrderNotifier notifier, OrderMapper orderMapper,
                             FulfilmentMapper fulfilmentMapper, Clock clock) {
        this.orderRepository = orderRepository;
        this.fulfilmentRepository = fulfilmentRepository;
        this.storeContextService = storeContextService;
        this.stateMachine = stateMachine;
        this.earningCalculator = earningCalculator;
        this.notifier = notifier;
        this.orderMapper = orderMapper;
        this.fulfilmentMapper = fulfilmentMapper;
        this.clock = clock;
    }

    public Mono<PageResponse<FulfilmentResponse>> list(CurrentUser caller, FulfilmentFilter filter, PageQuery page) {
        if (caller.hasPermission(Permission.ORDERS_READ)) {
            return search(criteria(filter.vendorId(), filter), page, fulfilmentMapper::toFullResponse);
        }
        return Mono.defer(() -> {
            rejectIfPresent(VENDOR_ID, filter.vendorId());
            return storeContextService.requireOwnStoreId(caller.userId());
        }).flatMap(storeId -> search(criteria(storeId, filter), page, fulfilmentMapper::toResponse));
    }

    public Mono<FulfilmentResponse> get(CurrentUser caller, String fulfilmentId) {
        if (caller.hasPermission(Permission.ORDERS_READ)) {
            return fulfilmentRepository.findById(fulfilmentId)
                    .switchIfEmpty(Mono.error(() -> new FulfilmentNotFoundException(fulfilmentId)))
                    .map(fulfilmentMapper::toFullResponse);
        }
        return storeContextService.requireOwnStoreId(caller.userId())
                .flatMap(storeId -> findOwned(storeId, fulfilmentId))
                .map(fulfilmentMapper::toResponse);
    }

    public Mono<FulfilmentResponse> ship(CurrentUser caller, String fulfilmentId, ShipItemRequest request) {
        Actor actor = Actor.vendor(caller.userId());
        return storeContextService.requireOwnStoreId(caller.userId())
                .flatMap(storeId -> findOwned(storeId, fulfilmentId)
                        .flatMap(fulfilment -> orderRepository.update(fulfilment.orderId(),
                                order -> ship(order, storeId, fulfilmentId, request, actor))))
                .onErrorMap(OrderNotFoundException.class, error -> new FulfilmentNotFoundException(fulfilmentId))
                .map(order -> {
                    OrderItem item = order.findItem(fulfilmentId)
                            .orElseThrow(() -> new FulfilmentNotFoundException(fulfilmentId));
                    notifier.orderShipped(order, item);
                    return fulfilmentMapper.toResponse(Fulfilment.of(order, item));
                });
    }

    public Mono<OrderResponse> deliver(CurrentUser manager, String orderId) {
        Actor actor = Actor.admin(manager.userId());
        return orderRepository.update(orderId, order -> {
                    stateMachine.requireTransition(order, OrderStatus.DELIVERED);
                    Instant now = clock.instant();
                    order.getItems().stream()
                            .filter(item -> item.getFulfilmentStatus() == FulfilmentStatus.SHIPPED)
                            .forEach(item -> item.deliver(now));
                    order.setDeliveredAt(now);
                    order.recordStatus(OrderStatus.DELIVERED, DELIVERED_REASON, actor, now);
                }, earningCalculator::earningsOf)
                .doOnNext(notifier::orderDelivered)
                .map(orderMapper::toFullResponse);
    }

    public Mono<DeliveryStatusResponse> deliveryStatus(String userId, String productId) {
        return fulfilmentRepository.findDelivered(userId, productId)
                .map(fulfilment -> new DeliveryStatusResponse(true, fulfilment.deliveredAt()))
                .defaultIfEmpty(new DeliveryStatusResponse(false, null));
    }

    public OrderStatus deriveStatus(List<OrderItem> items) {
        boolean allShipped = items.stream()
                .filter(item -> !item.isCancelled())
                .allMatch(OrderItem::isShippedOrDelivered);
        return allShipped ? OrderStatus.SHIPPED : OrderStatus.PARTIALLY_SHIPPED;
    }

    private Mono<PageResponse<FulfilmentResponse>> search(FulfilmentSearchCriteria criteria, PageQuery page,
                                                          Function<Fulfilment, FulfilmentResponse> view) {
        return Mono.zip(fulfilmentRepository.search(criteria, page).map(view).collectList(),
                        fulfilmentRepository.countMatching(criteria))
                .map(tuple -> PageResponse.of(tuple.getT1(), page, tuple.getT2()));
    }

    private Mono<Fulfilment> findOwned(String storeId, String fulfilmentId) {
        return fulfilmentRepository.findById(fulfilmentId)
                .filter(fulfilment -> fulfilment.belongsTo(storeId))
                .switchIfEmpty(Mono.error(() -> new FulfilmentNotFoundException(fulfilmentId)));
    }

    private void ship(Order order, String storeId, String itemId, ShipItemRequest request, Actor actor) {
        OrderItem item = order.findItem(itemId)
                .filter(candidate -> candidate.belongsTo(storeId))
                .orElseThrow(() -> new FulfilmentNotFoundException(itemId));
        if (!stateMachine.canShip(order.getStatus())) {
            throw new InvalidOrderStateException(order.getStatus(),
                    "Items of an order in status " + order.getStatus() + " cannot be shipped.");
        }
        if (!item.isPending()) {
            throw new InvalidOrderStateException(order.getStatus(),
                    "Fulfilment " + itemId + " is " + item.getFulfilmentStatus() + " and cannot be shipped.");
        }
        Instant now = clock.instant();
        item.ship(request.carrier(), request.trackingNumber(), now);
        OrderStatus derived = deriveStatus(order.getItems());
        order.setUpdatedAt(now);
        if (derived != order.getStatus()) {
            stateMachine.requireTransition(order, derived);
            if (derived == OrderStatus.SHIPPED) {
                order.setShippedAt(now);
            }
            order.recordStatus(derived, "Item " + item.getSku() + " shipped via " + request.carrier(), actor, now);
        }
    }

    private static FulfilmentSearchCriteria criteria(String vendorId, FulfilmentFilter filter) {
        return new FulfilmentSearchCriteria(vendorId, filter.orderId(), filter.status(), filter.from(), filter.to());
    }

    private static void rejectIfPresent(String parameter, Object value) {
        if (value != null) {
            throw new ValidationException(parameter, READ_ALL_REQUIRED, value);
        }
    }
}
