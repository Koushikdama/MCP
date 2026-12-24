package com.shopmcp.order.service;

import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.PaymentClient;
import com.shopmcp.order.client.dto.RefundRequest;
import com.shopmcp.order.client.dto.ReservationItemDto;
import com.shopmcp.order.client.dto.StockReturnRequest;
import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.dto.request.AcceptReturnRequest;
import com.shopmcp.order.dto.request.CreateReturnRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.ReturnResponse;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.entity.ReturnRequest;
import com.shopmcp.order.entity.ReturnStatus;
import com.shopmcp.order.exception.ErrorCode;
import com.shopmcp.order.exception.FulfilmentNotFoundException;
import com.shopmcp.order.exception.InvalidReturnStateException;
import com.shopmcp.order.exception.OrderNotFoundException;
import com.shopmcp.order.exception.OwnReturnDecisionException;
import com.shopmcp.order.exception.ReturnNotAllowedException;
import com.shopmcp.order.exception.ReturnNotFoundException;
import com.shopmcp.order.exception.ShopException;
import com.shopmcp.order.exception.StockReturnRejectedException;
import com.shopmcp.order.mapper.ReturnMapper;
import com.shopmcp.order.repository.ReturnRepository;
import com.shopmcp.order.repository.ReturnSearchCriteria;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.web.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ReturnService {

    static final String STOCK_RETURN_STEP = "customer_return_stock";
    private static final String REFUND_KEY_PREFIX = "refund:return:";
    private static final String REFUND_REASON = "Return ";
    private static final String NOT_DELIVERED = "Only delivered items can be returned.";
    private static final String WINDOW_CLOSED = "The return period for this item is over.";
    private static final String ALREADY_OPEN = "A return for this item is already open.";
    private static final Logger log = LoggerFactory.getLogger(ReturnService.class);

    private final ReturnRepository returnRepository;
    private final StoreContextService storeContextService;
    private final PaymentClient paymentClient;
    private final InventoryClient inventoryClient;
    private final ReturnNotifier notifier;
    private final ReturnMapper mapper;
    private final OrderMetrics metrics;
    private final OrderProperties properties;
    private final Clock clock;

    public ReturnService(ReturnRepository returnRepository, StoreContextService storeContextService,
                         PaymentClient paymentClient, InventoryClient inventoryClient, ReturnNotifier notifier,
                         ReturnMapper mapper, OrderMetrics metrics, OrderProperties properties, Clock clock) {
        this.returnRepository = returnRepository;
        this.storeContextService = storeContextService;
        this.paymentClient = paymentClient;
        this.inventoryClient = inventoryClient;
        this.notifier = notifier;
        this.mapper = mapper;
        this.metrics = metrics;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<ReturnResponse> request(CurrentUser customer, CreateReturnRequest request) {
        return returnRepository.create(request.orderId(), request.itemId(),
                        order -> open(customer, order, request))
                .doOnNext(notifier::requested)
                .map(mapper::toCustomerResponse);
    }

    public Mono<PageResponse<ReturnResponse>> list(CurrentUser caller, ReturnScope scope, String vendorId,
                                                   ReturnStatus status, PageQuery page) {
        return switch (scope) {
            case MINE -> search(new ReturnSearchCriteria(caller.userId(), null, status), page,
                    mapper::toCustomerResponse);
            case MY_STORE -> storeContextService.requireOwnStoreId(caller.userId())
                    .flatMap(storeId -> search(new ReturnSearchCriteria(null, storeId, status), page,
                            mapper::toStoreResponse));
            case ALL -> {
                if (!caller.hasPermission(Permission.ORDERS_READ)) {
                    yield Mono.error(new ShopException(ErrorCode.FORBIDDEN, "Listing all returns requires the "
                            + Permission.ORDERS_READ.value() + " permission."));
                }
                yield search(new ReturnSearchCriteria(null, vendorId, status), page, mapper::toFullResponse);
            }
        };
    }

    public Mono<ReturnResponse> get(CurrentUser caller, String returnId) {
        return find(returnId).flatMap(request -> {
            if (caller.hasPermission(Permission.ORDERS_READ)) {
                return Mono.just(mapper.toFullResponse(request));
            }
            if (request.userId().equals(caller.userId())) {
                return Mono.just(mapper.toCustomerResponse(request));
            }
            return requireStoreOwner(caller, request).map(mapper::toStoreResponse);
        });
    }

    public Mono<ReturnResponse> cancel(CurrentUser customer, String returnId) {
        return find(returnId)
                .filter(request -> request.userId().equals(customer.userId()))
                .switchIfEmpty(Mono.error(() -> new ReturnNotFoundException(returnId)))
                .flatMap(request -> returnRepository.change(returnId, (current, order) -> close(order,
                        requireRequested(current).cancelled(Actor.user(customer.userId()), clock.instant()))))
                .map(mapper::toCustomerResponse);
    }

    public Mono<ReturnResponse> reject(CurrentUser caller, String returnId, String note) {
        return decide(caller, returnId, (actor, view) -> returnRepository.change(returnId, (current, order) ->
                        close(order, requireRequested(current).rejected(note.trim(), actor, clock.instant())))
                .doOnNext(notifier::rejected)
                .map(view));
    }

    public Mono<ReturnResponse> accept(CurrentUser caller, String returnId, AcceptReturnRequest request) {
        return decide(caller, returnId, (actor, view) -> returnRepository.change(returnId, (current, order) ->
                        current.status() == ReturnStatus.ACCEPTED ? current : requireRequested(current)
                                .accepted(request.restock(), request.note(), actor, clock.instant()))
                .flatMap(this::finish)
                .map(view));
    }

    public Mono<ReturnRequest> finish(ReturnRequest accepted) {
        return refund(accepted)
                .flatMap(paymentStatus -> returnStock(accepted)
                        .then(Mono.defer(() -> returnRepository.change(accepted.id(), (current, order) ->
                                complete(current, order, paymentStatus)))))
                .doOnNext(notifier::completed);
    }

    private ReturnRequest open(CurrentUser customer, Order order, CreateReturnRequest request) {
        if (!order.getUserId().equals(customer.userId())) {
            throw new OrderNotFoundException(order.getId());
        }
        OrderItem item = order.findItem(request.itemId())
                .orElseThrow(() -> new FulfilmentNotFoundException(request.itemId()));
        Instant now = clock.instant();
        if (item.getOpenReturnId() != null) {
            throw new ReturnNotAllowedException(ALREADY_OPEN);
        }
        if (!item.isDelivered()) {
            throw new ReturnNotAllowedException(NOT_DELIVERED);
        }
        if (!now.isBefore(item.getDeliveredAt().plus(properties.returns().window()))) {
            throw new ReturnNotAllowedException(WINDOW_CLOSED);
        }
        if (request.quantity() > item.returnableQuantity()) {
            throw new ReturnNotAllowedException("You can return at most " + item.returnableQuantity()
                    + " of this item.");
        }
        ReturnRequest opened = ReturnRequest.requested(Ids.newId(), order, item, request.quantity(),
                request.reason(), request.comment(), now);
        item.openReturn(opened.id(), now);
        order.setUpdatedAt(now);
        return opened;
    }

    private Mono<ReturnResponse> decide(CurrentUser caller, String returnId, Decision decision) {
        return find(returnId).flatMap(request -> {
            if (!caller.hasPermission(Permission.ORDERS_MANAGE)) {
                return requireStoreOwner(caller, request)
                        .flatMap(owned -> decision.apply(Actor.vendor(caller.userId()), mapper::toStoreResponse));
            }
            if (request.userId().equals(caller.userId())) {
                return Mono.error(new OwnReturnDecisionException());
            }
            return decision.apply(Actor.admin(caller.userId()), mapper::toFullResponse);
        });
    }

    private Mono<ReturnRequest> requireStoreOwner(CurrentUser caller, ReturnRequest request) {
        return storeContextService.findOwnStoreId(caller.userId())
                .filter(storeId -> storeId.filter(request.vendorId()::equals).isPresent())
                .switchIfEmpty(Mono.error(() -> new ReturnNotFoundException(request.id())))
                .then(storeContextService.requireOwnStoreId(caller.userId()))
                .thenReturn(request);
    }

    private Mono<ReturnRequest> find(String returnId) {
        return returnRepository.findById(returnId)
                .switchIfEmpty(Mono.error(() -> new ReturnNotFoundException(returnId)));
    }

    private Mono<Optional<PaymentStatusSnapshot>> refund(ReturnRequest request) {
        if (request.refundAmount().signum() == 0) {
            return Mono.just(Optional.empty());
        }
        return paymentClient.refund(request.paymentId(), new RefundRequest(request.refundAmount(),
                        REFUND_REASON + request.reason(), REFUND_KEY_PREFIX + request.id()))
                .map(payment -> Optional.of(payment.status()));
    }

    private Mono<Void> returnStock(ReturnRequest request) {
        if (!request.restock()) {
            return Mono.empty();
        }
        return inventoryClient.returnStock(new StockReturnRequest(request.orderId(), request.id(),
                        List.of(new ReservationItemDto(request.productId(), request.quantity()))))
                .then()
                .onErrorResume(StockReturnRejectedException.class, error -> {
                    log.atError().setMessage("Inventory refused the stock of a refunded return")
                            .addKeyValue("returnId", request.id())
                            .addKeyValue("error", error.getMessage())
                            .log();
                    metrics.compensationFailed(STOCK_RETURN_STEP);
                    return Mono.empty();
                });
    }

    private ReturnRequest complete(ReturnRequest current, Order order,
                                   Optional<PaymentStatusSnapshot> paymentStatus) {
        if (current.status() != ReturnStatus.ACCEPTED) {
            return current;
        }
        Instant now = clock.instant();
        item(order, current).completeReturn(current.quantity(), now);
        paymentStatus.filter(PaymentStatusSnapshot.REFUNDED::equals).ifPresent(order::setPaymentStatus);
        order.setUpdatedAt(now);
        return current.completed(now);
    }

    private static ReturnRequest close(Order order, ReturnRequest closed) {
        item(order, closed).closeReturn(closed.updatedAt());
        order.setUpdatedAt(closed.updatedAt());
        return closed;
    }

    private static OrderItem item(Order order, ReturnRequest request) {
        return order.findItem(request.itemId())
                .orElseThrow(() -> new FulfilmentNotFoundException(request.itemId()));
    }

    private static ReturnRequest requireRequested(ReturnRequest request) {
        if (request.status() != ReturnStatus.REQUESTED) {
            throw new InvalidReturnStateException(request.status());
        }
        return request;
    }

    private Mono<PageResponse<ReturnResponse>> search(ReturnSearchCriteria criteria, PageQuery page,
                                                      Function<ReturnRequest, ReturnResponse> view) {
        return Mono.zip(returnRepository.search(criteria, page).map(view).collectList(),
                        returnRepository.count(criteria))
                .map(parts -> PageResponse.of(parts.getT1(), page, parts.getT2()));
    }

    @FunctionalInterface
    private interface Decision {

        Mono<ReturnResponse> apply(Actor actor, Function<ReturnRequest, ReturnResponse> view);
    }
}
