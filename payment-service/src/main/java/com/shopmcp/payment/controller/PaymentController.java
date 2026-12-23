package com.shopmcp.payment.controller;

import com.shopmcp.payment.config.OpenApiConfig;
import com.shopmcp.payment.dto.request.PaymentSearchRequest;
import com.shopmcp.payment.dto.response.PageResponse;
import com.shopmcp.payment.dto.response.PaymentResponse;
import com.shopmcp.payment.exception.ValidationException;
import com.shopmcp.payment.security.CurrentUserResolver;
import com.shopmcp.payment.security.Permission;
import com.shopmcp.payment.service.PaymentQueryService;
import com.shopmcp.payment.validation.ValidationPatterns;
import com.shopmcp.payment.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "payments")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class PaymentController {

    private static final String ORDER_ID = "orderId";
    private static final String ORDER_ID_REQUIRED = "must not be blank";

    private final PaymentQueryService queryService;
    private final CurrentUserResolver currentUserResolver;

    public PaymentController(PaymentQueryService queryService, CurrentUserResolver currentUserResolver) {
        this.queryService = queryService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "List payments",
            description = "With payments:read: the payment ledger with status, order, user and date range filters, "
                    + "paged and sorted. Otherwise: the caller's payment attempts for one order (orderId required), "
                    + "newest first, paged; the other filters and sort are ignored.")
    @ApiResponse(responseCode = "200", description = "A page of payments, possibly empty")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED")
    public Mono<PageResponse<PaymentResponse>> list(
            @ParameterObject @Valid @ModelAttribute PaymentSearchRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(user -> user.hasPermission(Permission.PAYMENTS_READ)
                        ? queryService.search(request)
                        : listOwn(user.userId(), request));
    }

    @GetMapping("/{paymentId}")
    @Operation(summary = "Get a payment",
            description = "One payment with its refunds. With payments:read any payment, including userId; "
                    + "otherwise only the caller's own payments.")
    @ApiResponse(responseCode = "200", description = "The payment")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED")
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED")
    @ApiResponse(responseCode = "404", description = "PAYMENT_NOT_FOUND")
    public Mono<PaymentResponse> getById(
            @PathVariable @Pattern(regexp = ValidationPatterns.UUID) String paymentId) {
        return currentUserResolver.currentUser()
                .flatMap(user -> user.hasPermission(Permission.PAYMENTS_READ)
                        ? queryService.findById(paymentId)
                        : queryService.findOwnById(user.userId(), paymentId));
    }

    private Mono<PageResponse<PaymentResponse>> listOwn(String userId, PaymentSearchRequest request) {
        if (request.orderId() == null) {
            return Mono.error(() -> new ValidationException(ORDER_ID, ORDER_ID_REQUIRED, null));
        }
        return queryService.findOwnByOrder(userId, request.orderId(),
                PageQuery.of(request.page(), request.size()));
    }
}
