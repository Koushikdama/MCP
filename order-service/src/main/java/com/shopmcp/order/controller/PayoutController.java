package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.CreatePayoutRequest;
import com.shopmcp.order.dto.response.BalanceResponse;
import com.shopmcp.order.dto.response.EarningResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.PayoutResponse;
import com.shopmcp.order.entity.EarningStatus;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.PayoutService;
import com.shopmcp.order.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/payouts")
@Tag(name = "Payouts", description = "Vendor earnings, commission and payouts")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class PayoutController {

    private static final String VENDOR_ID = "vendorId";

    private final CurrentUserResolver currentUserResolver;
    private final PayoutService payoutService;

    public PayoutController(CurrentUserResolver currentUserResolver, PayoutService payoutService) {
        this.currentUserResolver = currentUserResolver;
        this.payoutService = payoutService;
    }

    @GetMapping("/balance")
    @Operation(summary = "My store balance",
            description = "What the caller's shop is owed now, what is still in the return period, and what was paid.")
    public Mono<BalanceResponse> balance() {
        return currentUserResolver.currentUser().flatMap(payoutService::ownBalance);
    }

    @GetMapping("/balances")
    @Operation(summary = "Balances of all stores", description = "Highest unpaid amount first.")
    public Mono<PageResponse<BalanceResponse>> balances(@RequestParam(required = false) Integer page,
                                                        @RequestParam(required = false) Integer size) {
        return payoutService.balances(PageQuery.of(page, size));
    }

    @GetMapping("/earnings")
    @Operation(summary = "List earnings",
            description = "One line per delivered item. With payouts:read, every shop; otherwise the caller's own.")
    public Mono<PageResponse<EarningResponse>> earnings(@RequestParam(required = false) String vendorId,
                                                        @RequestParam(required = false) String status,
                                                        @RequestParam(required = false) Integer page,
                                                        @RequestParam(required = false) Integer size) {
        String vendorFilter = QueryParams.optionalUuid(vendorId, VENDOR_ID);
        EarningStatus statusFilter = QueryParams.enumValue(status, EarningStatus.class, "status");
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUser()
                .flatMap(user -> payoutService.earnings(user, vendorFilter, statusFilter, pageQuery));
    }

    @GetMapping
    @Operation(summary = "List payouts",
            description = "With payouts:read, every shop; otherwise the caller's own.")
    public Mono<PageResponse<PayoutResponse>> payouts(@RequestParam(required = false) String vendorId,
                                                      @RequestParam(required = false) Integer page,
                                                      @RequestParam(required = false) Integer size) {
        String vendorFilter = QueryParams.optionalUuid(vendorId, VENDOR_ID);
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUser()
                .flatMap(user -> payoutService.payouts(user, vendorFilter, pageQuery));
    }

    @GetMapping("/{payoutId}")
    @Operation(summary = "Get a payout")
    public Mono<PayoutResponse> get(@PathVariable String payoutId) {
        String id = QueryParams.uuid(payoutId, "payoutId");
        return currentUserResolver.currentUser().flatMap(user -> payoutService.get(user, id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Record a payout",
            description = "Marks everything the shop is owed now as paid. It records the payment and moves no money.")
    public Mono<PayoutResponse> pay(@Valid @RequestBody CreatePayoutRequest request) {
        return currentUserResolver.currentUser().flatMap(user -> payoutService.pay(user, request));
    }
}
