package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.CancelOrderRequest;
import com.shopmcp.order.dto.request.CheckoutRequest;
import com.shopmcp.order.dto.request.PayOrderRequest;
import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.dto.response.OrderSummaryResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.CheckoutService;
import com.shopmcp.order.service.FulfilmentService;
import com.shopmcp.order.service.OrderCancellationService;
import com.shopmcp.order.service.OrderFilter;
import com.shopmcp.order.service.OrderQueryService;
import com.shopmcp.order.service.PaymentOrchestrationService;
import com.shopmcp.order.web.PageQuery;
import com.shopmcp.order.web.SortQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Checkout, payment, order history and order management")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class OrderController {

    private static final String STATUS = "status";
    private static final String ORDER_ID = "orderId";
    private static final String USER_ID = "userId";
    private static final String VENDOR_ID = "vendorId";
    private static final String FROM = "from";
    private static final String TO = "to";

    private final CurrentUserResolver currentUserResolver;
    private final CheckoutService checkoutService;
    private final PaymentOrchestrationService paymentService;
    private final OrderQueryService queryService;
    private final OrderCancellationService cancellationService;
    private final FulfilmentService fulfilmentService;

    public OrderController(CurrentUserResolver currentUserResolver, CheckoutService checkoutService,
                           PaymentOrchestrationService paymentService, OrderQueryService queryService,
                           OrderCancellationService cancellationService, FulfilmentService fulfilmentService) {
        this.currentUserResolver = currentUserResolver;
        this.checkoutService = checkoutService;
        this.paymentService = paymentService;
        this.queryService = queryService;
        this.cancellationService = cancellationService;
        this.fulfilmentService = fulfilmentService;
    }

    @PostMapping("/checkout")
    @Operation(summary = "Check out the cart",
            description = "Creates an order from the caller's cart and reserves stock. Requires Idempotency-Key.")
    public Mono<ResponseEntity<Object>> checkout(
            @RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody CheckoutRequest request) {
        String key = QueryParams.uuid(idempotencyKey, IdempotentResponses.IDEMPOTENCY_KEY);
        return currentUserResolver.currentUser()
                .flatMap(user -> checkoutService.checkout(user, key, request))
                .map(IdempotentResponses::toResponseEntity);
    }

    @PostMapping("/{orderId}/pay")
    @Operation(summary = "Pay for an order",
            description = "Charges the order total and confirms the order. Requires Idempotency-Key.")
    public Mono<ResponseEntity<Object>> pay(
            @PathVariable String orderId,
            @RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody PayOrderRequest request) {
        String id = QueryParams.uuid(orderId, ORDER_ID);
        String key = QueryParams.uuid(idempotencyKey, IdempotentResponses.IDEMPOTENCY_KEY);
        return currentUserResolver.currentUser()
                .flatMap(user -> paymentService.pay(user, id, key, request))
                .map(IdempotentResponses::toResponseEntity);
    }

    @GetMapping
    @Operation(summary = "List orders",
            description = "With orders:read, searches all orders by status, user, vendor and creation time; "
                    + "otherwise pages through the caller's own orders.")
    public Mono<PageResponse<OrderSummaryResponse>> listOrders(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String vendorId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        OrderStatus orderStatus = QueryParams.enumValue(status, OrderStatus.class, STATUS);
        String userFilter = QueryParams.optionalUuid(userId, USER_ID);
        String vendorFilter = QueryParams.optionalUuid(vendorId, VENDOR_ID);
        Instant fromInstant = QueryParams.instant(from, FROM);
        Instant toInstant = QueryParams.instant(to, TO);
        QueryParams.requireOrdered(fromInstant, toInstant, TO);
        OrderFilter filter = new OrderFilter(orderStatus, userFilter, vendorFilter, fromInstant, toInstant);
        PageQuery pageQuery = PageQuery.of(page, size);
        SortQuery sortQuery = SortQuery.parse(sort, OrderQueryService.SORT_FIELDS, OrderQueryService.DEFAULT_SORT);
        return currentUserResolver.currentUser()
                .flatMap(user -> queryService.list(user, filter, pageQuery, sortQuery));
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Get an order",
            description = "With orders:read, any order including user, reservation and history actors; "
                    + "otherwise one of the caller's own orders.")
    public Mono<OrderResponse> getOrder(
            @PathVariable String orderId) {
        String id = QueryParams.uuid(orderId, ORDER_ID);
        return currentUserResolver.currentUser()
                .flatMap(user -> queryService.get(user, id));
    }

    @PostMapping("/{orderId}/cancel")
    @Operation(summary = "Cancel an order",
            description = "Cancels an unpaid order, or refunds a confirmed order that has not shipped. "
                    + "With orders:manage, any order can be cancelled and a reason is required; "
                    + "otherwise only the caller's own orders.")
    public Mono<OrderResponse> cancel(
            @PathVariable String orderId,
            @Valid @RequestBody(required = false) CancelOrderRequest request) {
        String id = QueryParams.uuid(orderId, ORDER_ID);
        String reason = request == null ? null : request.reason();
        return currentUserResolver.currentUser()
                .flatMap(user -> cancellationService.cancel(user, id, reason));
    }

    @PostMapping("/{orderId}/deliver")
    @Operation(summary = "Mark delivered", description = "Moves a SHIPPED order to DELIVERED.")
    public Mono<OrderResponse> deliver(
            @PathVariable String orderId) {
        String id = QueryParams.uuid(orderId, ORDER_ID);
        return currentUserResolver.currentUser()
                .flatMap(user -> fulfilmentService.deliver(user, id));
    }
}
