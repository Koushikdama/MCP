package com.shopmcp.order.service;

import com.shopmcp.order.client.CartClient;
import com.shopmcp.order.client.InventoryClient;
import com.shopmcp.order.client.ProductClient;
import com.shopmcp.order.client.UserClient;
import com.shopmcp.order.client.dto.AddressDto;
import com.shopmcp.order.client.dto.CartDto;
import com.shopmcp.order.client.dto.CartLineDto;
import com.shopmcp.order.client.dto.ProductSnapshotDto;
import com.shopmcp.order.client.dto.ReservationDto;
import com.shopmcp.order.client.dto.ReservationItemDto;
import com.shopmcp.order.client.dto.ReservationRequest;
import com.shopmcp.order.client.dto.UnavailableStockDto;
import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.dto.request.CheckoutRequest;
import com.shopmcp.order.dto.response.CouponPreviewResponse;
import com.shopmcp.order.dto.response.UnavailableItemResponse;
import com.shopmcp.order.dto.response.UnpurchasableItemResponse;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.IdempotencyScope;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.ShippingAddress;
import com.shopmcp.order.entity.StatusHistoryEntry;
import com.shopmcp.order.exception.CartEmptyException;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.InsufficientStockException;
import com.shopmcp.order.exception.OrderNumberCollisionException;
import com.shopmcp.order.exception.ProductNotPurchasableException;
import com.shopmcp.order.exception.StockUnavailableException;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.repository.OrderRepository;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

@Service
public class CheckoutService {

    public static final String CHECKOUT_PATH = "/api/orders/checkout";
    static final String CHECKOUT_REASON = "Checkout";
    static final String OUT_OF_STOCK_REASON = "OUT_OF_STOCK";
    static final String INVENTORY_UNAVAILABLE_REASON = "INVENTORY_UNAVAILABLE";
    private static final int ORDER_NUMBER_RETRIES = 2;
    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    private final IdempotencyService idempotency;
    private final CartClient cartClient;
    private final UserClient userClient;
    private final ProductClient productClient;
    private final InventoryClient inventoryClient;
    private final StoreContextService storeContextService;
    private final CouponService couponService;
    private final PricingCalculator pricing;
    private final OrderNumberGenerator numberGenerator;
    private final OrderRepository orderRepository;
    private final OrderStateMachine stateMachine;
    private final OrderNotifier notifier;
    private final OrderMapper orderMapper;
    private final OrderProperties properties;
    private final Clock clock;

    public CheckoutService(IdempotencyService idempotency, CartClient cartClient, UserClient userClient,
                           ProductClient productClient, InventoryClient inventoryClient,
                           StoreContextService storeContextService, CouponService couponService,
                           PricingCalculator pricing,
                           OrderNumberGenerator numberGenerator, OrderRepository orderRepository,
                           OrderStateMachine stateMachine, OrderNotifier notifier, OrderMapper orderMapper,
                           OrderProperties properties, Clock clock) {
        this.idempotency = idempotency;
        this.cartClient = cartClient;
        this.userClient = userClient;
        this.productClient = productClient;
        this.inventoryClient = inventoryClient;
        this.storeContextService = storeContextService;
        this.couponService = couponService;
        this.pricing = pricing;
        this.numberGenerator = numberGenerator;
        this.orderRepository = orderRepository;
        this.stateMachine = stateMachine;
        this.notifier = notifier;
        this.orderMapper = orderMapper;
        this.properties = properties;
        this.clock = clock;
    }

    public Mono<IdempotentResult> checkout(CurrentUser user, String idempotencyKey, CheckoutRequest request) {
        IdempotentRequest idempotentRequest = new IdempotentRequest(user.userId(), IdempotencyScope.CHECKOUT,
                idempotencyKey, CHECKOUT_PATH, request);
        return idempotency.execute(idempotentRequest, () -> placeOrder(user, request)
                .map(order -> IdempotentResult.created(orderMapper.toResponse(order), order.getId())));
    }

    public Mono<CouponPreviewResponse> previewCoupon(CurrentUser user, String code) {
        return requireCart(user.userId())
                .flatMap(cart -> Mono.zip(productClient.findByIds(productIds(cart)),
                                storeContextService.findOwnStoreId(user.userId()),
                                couponService.find(user.userId(), code))
                        .map(parts -> preview(cart.items(), parts.getT1(), parts.getT2().orElse(null),
                                parts.getT3().orElseThrow())));
    }

    private CouponPreviewResponse preview(List<CartLineDto> lines, List<ProductSnapshotDto> products,
                                          String ownStoreId, AppliedCoupon applied) {
        Instant now = clock.instant();
        List<OrderItem> items = toItems(lines, products, ownStoreId, now);
        OrderTotals totals = pricing.totals(items, applied.requireDiscount(pricing.subtotal(items), now));
        return new CouponPreviewResponse(applied.coupon().code(), applied.coupon().description(), totals.subtotal(),
                totals.discount(), totals.shippingFee(), totals.totalAmount(), Money.CURRENCY);
    }

    private Mono<CartDto> requireCart(String userId) {
        return cartClient.getCart(userId)
                .filter(cart -> !cart.isEmpty())
                .switchIfEmpty(Mono.error(CartEmptyException::new));
    }

    private static List<String> productIds(CartDto cart) {
        return cart.items().stream().map(CartLineDto::productId).distinct().toList();
    }

    private Mono<Order> placeOrder(CurrentUser user, CheckoutRequest request) {
        return requireCart(user.userId())
                .flatMap(cart -> loadSnapshot(user, request, cart))
                .flatMap(this::insertWithUniqueNumber)
                .flatMap(this::reserve)
                .flatMap(order -> clearCart(order.getUserId()).thenReturn(order))
                .doOnNext(notifier::orderPlaced);
    }

    private Mono<Order> loadSnapshot(CurrentUser user, CheckoutRequest request, CartDto cart) {
        return Mono.zip(userClient.getAddress(user.userId(), request.addressId()),
                        productClient.findByIds(productIds(cart)),
                        storeContextService.findOwnStoreId(user.userId()),
                        couponService.find(user.userId(), request.couponCode()))
                .map(tuple -> buildOrder(user, request, cart.items(), tuple.getT1(), tuple.getT2(),
                        tuple.getT3().orElse(null), tuple.getT4()));
    }

    private Order buildOrder(CurrentUser user, CheckoutRequest request, List<CartLineDto> lines,
                             AddressDto address, List<ProductSnapshotDto> products, String ownStoreId,
                             Optional<AppliedCoupon> coupon) {
        Instant now = clock.instant();
        List<OrderItem> items = toItems(lines, products, ownStoreId, now);
        BigDecimal discount = coupon.map(applied -> applied.requireDiscount(pricing.subtotal(items), now))
                .orElse(Money.normalize(BigDecimal.ZERO));
        pricing.spreadDiscount(items, discount);
        OrderTotals totals = pricing.totals(items, discount);
        Order order = new Order();
        order.setId(Ids.newId());
        order.setUserId(user.userId());
        order.setStatus(OrderStatus.PENDING_PAYMENT);
        order.setCurrency(Money.CURRENCY);
        order.setItems(items);
        order.setSubtotal(totals.subtotal());
        order.setCouponCode(coupon.map(applied -> applied.coupon().code()).orElse(null));
        order.setDiscount(totals.discount());
        order.setShippingFee(totals.shippingFee());
        order.setTotalAmount(totals.totalAmount());
        order.setItemCount(totals.itemCount());
        order.setShippingAddress(new ShippingAddress(address.fullName(), address.phone(), address.line1(),
                address.line2(), address.city(), address.state(), address.postalCode(), address.country()));
        order.setNote(request.note());
        order.setExpiresAt(now.plus(properties.paymentWindow()));
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        Actor actor = Actor.user(user.userId());
        order.setStatusHistory(List.of(new StatusHistoryEntry(Ids.newId(), null, OrderStatus.PENDING_PAYMENT,
                CHECKOUT_REASON, actor.id(), actor.role(), now)));
        return order;
    }

    private List<OrderItem> toItems(List<CartLineDto> lines, List<ProductSnapshotDto> products, String ownStoreId,
                                    Instant now) {
        Map<String, ProductSnapshotDto> byId = products.stream()
                .collect(Collectors.toMap(ProductSnapshotDto::id, Function.identity(), (first, second) -> first));
        requirePurchasable(lines, byId, ownStoreId);
        return lines.stream().map(line -> toItem(line, byId.get(line.productId()), now)).toList();
    }

    private void requirePurchasable(List<CartLineDto> lines, Map<String, ProductSnapshotDto> products,
                                    String ownStoreId) {
        List<UnpurchasableItemResponse> problems = new ArrayList<>();
        lines.forEach(line -> {
            ProductSnapshotDto product = products.get(line.productId());
            if (product == null) {
                problems.add(new UnpurchasableItemResponse(line.productId(), UnpurchasableItemResponse.NOT_FOUND));
            } else if (product.vendorId().equals(ownStoreId)) {
                problems.add(new UnpurchasableItemResponse(line.productId(), UnpurchasableItemResponse.OWN_PRODUCT));
            } else if (!product.purchasable()) {
                problems.add(new UnpurchasableItemResponse(line.productId(),
                        UnpurchasableItemResponse.NOT_PURCHASABLE));
            }
        });
        if (!problems.isEmpty()) {
            throw new ProductNotPurchasableException(problems);
        }
    }

    private OrderItem toItem(CartLineDto line, ProductSnapshotDto product, Instant now) {
        OrderItem item = new OrderItem();
        item.setId(Ids.newId());
        item.setProductId(product.id());
        item.setVendorId(product.vendorId());
        item.setSku(product.sku());
        item.setProductName(product.name());
        item.setImageUrl(product.primaryImageUrl());
        item.setUnitPrice(Money.normalize(product.price()));
        item.setQuantity(line.quantity());
        item.setLineTotal(pricing.lineTotal(product.price(), line.quantity()));
        item.setFulfilmentStatus(FulfilmentStatus.PENDING);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);
        return item;
    }

    private Mono<Order> insertWithUniqueNumber(Order order) {
        return Mono.defer(() -> {
                    order.setOrderNumber(numberGenerator.next());
                    return orderRepository.insert(order);
                })
                .retryWhen(Retry.max(ORDER_NUMBER_RETRIES)
                        .filter(OrderNumberCollisionException.class::isInstance)
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()));
    }

    private Mono<Order> reserve(Order order) {
        List<ReservationItemDto> items = order.getItems().stream()
                .map(item -> new ReservationItemDto(item.getProductId(), item.getQuantity()))
                .toList();
        return inventoryClient.reserve(new ReservationRequest(order.getId(), items, properties.reservationTtlMinutes()))
                .flatMap(reservation -> attachReservation(order.getId(), reservation))
                .onErrorResume(StockUnavailableException.class, error -> cancelAfterFailedReservation(order.getId(),
                        CancellationReason.OUT_OF_STOCK, OUT_OF_STOCK_REASON)
                        .then(Mono.error(insufficientStock(order, error.unavailableItems()))))
                .onErrorResume(CheckoutService::isDownstreamFailure, error ->
                        cancelAfterFailedReservation(order.getId(), null, INVENTORY_UNAVAILABLE_REASON)
                                .then(Mono.error(error)));
    }

    private Mono<Order> attachReservation(String orderId, ReservationDto reservation) {
        return orderRepository.update(orderId, order -> {
            order.setReservationId(reservation.reservationId());
            if (reservation.expiresAt() != null) {
                order.setExpiresAt(reservation.expiresAt());
            }
            order.setUpdatedAt(clock.instant());
        });
    }

    private Mono<Order> cancelAfterFailedReservation(String orderId, CancellationReason reason, String historyReason) {
        return orderRepository.update(orderId, order -> {
            stateMachine.requireTransition(order, OrderStatus.CANCELLED);
            order.cancel(reason, historyReason, Actor.system(), clock.instant());
        });
    }

    private InsufficientStockException insufficientStock(Order order, List<UnavailableStockDto> unavailable) {
        List<UnavailableItemResponse> items = unavailable.stream()
                .map(stock -> new UnavailableItemResponse(stock.productId(), productName(order, stock.productId()),
                        stock.requested(), stock.available()))
                .toList();
        return new InsufficientStockException(order.getId(), items);
    }

    private static String productName(Order order, String productId) {
        return order.getItems().stream()
                .filter(item -> item.getProductId().equals(productId))
                .findFirst()
                .map(OrderItem::getProductName)
                .orElse(productId);
    }

    private Mono<Void> clearCart(String userId) {
        return cartClient.clearCart(userId)
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Could not clear cart after checkout")
                            .addKeyValue("userId", userId)
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                });
    }

    private static boolean isDownstreamFailure(Throwable error) {
        return error instanceof DownstreamUnavailableException || error instanceof DownstreamTimeoutException;
    }
}
