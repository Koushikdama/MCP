package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.ShipItemRequest;
import com.shopmcp.order.dto.response.FulfilmentResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.FulfilmentFilter;
import com.shopmcp.order.service.FulfilmentService;
import com.shopmcp.order.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/fulfilments")
@Tag(name = "Fulfilments", description = "Order lines a shop has to ship")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class FulfilmentController {

    private static final String FULFILMENT_ID = "fulfilmentId";
    private static final String VENDOR_ID = "vendorId";
    private static final String ORDER_ID = "orderId";
    private static final String STATUS = "status";
    private static final String FROM = "from";
    private static final String TO = "to";

    private final CurrentUserResolver currentUserResolver;
    private final FulfilmentService fulfilmentService;

    public FulfilmentController(CurrentUserResolver currentUserResolver, FulfilmentService fulfilmentService) {
        this.currentUserResolver = currentUserResolver;
        this.fulfilmentService = fulfilmentService;
    }

    @GetMapping
    @Operation(summary = "List fulfilments",
            description = "Order lines of paid orders, newest first. With orders:read, lines of every shop "
                    + "filtered by vendorId, orderId, status and placement time, including the buyer; "
                    + "otherwise only the lines of the caller's own shop.")
    public Mono<PageResponse<FulfilmentResponse>> listFulfilments(
            @RequestParam(required = false) String vendorId,
            @RequestParam(required = false) String orderId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        String vendorFilter = QueryParams.optionalUuid(vendorId, VENDOR_ID);
        String orderFilter = QueryParams.optionalUuid(orderId, ORDER_ID);
        FulfilmentStatus statusFilter = QueryParams.enumValue(status, FulfilmentStatus.class, STATUS);
        Instant fromInstant = QueryParams.instant(from, FROM);
        Instant toInstant = QueryParams.instant(to, TO);
        QueryParams.requireOrdered(fromInstant, toInstant, TO);
        FulfilmentFilter filter = new FulfilmentFilter(vendorFilter, orderFilter, statusFilter, fromInstant,
                toInstant);
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUser()
                .flatMap(user -> fulfilmentService.list(user, filter, pageQuery));
    }

    @GetMapping("/{fulfilmentId}")
    @Operation(summary = "Get a fulfilment",
            description = "With orders:read, any line including the buyer; otherwise a line of the caller's own "
                    + "shop.")
    public Mono<FulfilmentResponse> getFulfilment(
            @PathVariable String fulfilmentId) {
        String id = QueryParams.uuid(fulfilmentId, FULFILMENT_ID);
        return currentUserResolver.currentUser()
                .flatMap(user -> fulfilmentService.get(user, id));
    }

    @PostMapping("/{fulfilmentId}/ship")
    @Operation(summary = "Ship a fulfilment",
            description = "Marks a pending line of the caller's own shop as shipped and rolls the order status up.")
    public Mono<FulfilmentResponse> ship(
            @PathVariable String fulfilmentId,
            @Valid @RequestBody ShipItemRequest request) {
        String id = QueryParams.uuid(fulfilmentId, FULFILMENT_ID);
        return currentUserResolver.currentUser()
                .flatMap(user -> fulfilmentService.ship(user, id, request));
    }
}
