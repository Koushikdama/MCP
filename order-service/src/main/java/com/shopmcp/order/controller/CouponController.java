package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.CouponPreviewRequest;
import com.shopmcp.order.dto.request.CouponRequest;
import com.shopmcp.order.dto.response.CouponPreviewResponse;
import com.shopmcp.order.dto.response.CouponResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.CheckoutService;
import com.shopmcp.order.service.CouponService;
import com.shopmcp.order.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/coupons")
@Tag(name = "Coupons", description = "Discount codes")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class CouponController {

    private final CurrentUserResolver currentUserResolver;
    private final CouponService couponService;
    private final CheckoutService checkoutService;

    public CouponController(CurrentUserResolver currentUserResolver, CouponService couponService,
                            CheckoutService checkoutService) {
        this.currentUserResolver = currentUserResolver;
        this.couponService = couponService;
        this.checkoutService = checkoutService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a coupon",
            description = "PERCENT or FIXED, with an expiry and optional limits. Codes are stored in upper case.")
    public Mono<CouponResponse> create(@Valid @RequestBody CouponRequest request) {
        return currentUserResolver.currentUser().flatMap(user -> couponService.create(user, request));
    }

    @GetMapping
    @Operation(summary = "List coupons", description = "Newest first, optionally only active or inactive ones.")
    public Mono<PageResponse<CouponResponse>> list(@RequestParam(required = false) Boolean active,
                                                   @RequestParam(required = false) Integer page,
                                                   @RequestParam(required = false) Integer size) {
        return couponService.list(active, PageQuery.of(page, size));
    }

    @GetMapping("/{code}")
    @Operation(summary = "Get a coupon", description = "Includes how often it was used.")
    public Mono<CouponResponse> get(@PathVariable String code) {
        return couponService.get(QueryParams.couponCode(code));
    }

    @PutMapping("/{code}")
    @Operation(summary = "Update a coupon",
            description = "Replaces the rules and keeps the usage count. Set active to false to switch it off.")
    public Mono<CouponResponse> update(@PathVariable String code, @Valid @RequestBody CouponRequest request) {
        return couponService.update(QueryParams.couponCode(code), request);
    }

    @PostMapping("/preview")
    @Operation(summary = "Try a coupon on my cart",
            description = "Shows the discount and total for the caller's cart without using the coupon.")
    public Mono<CouponPreviewResponse> preview(@Valid @RequestBody CouponPreviewRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(user -> checkoutService.previewCoupon(user, request.code()));
    }
}
