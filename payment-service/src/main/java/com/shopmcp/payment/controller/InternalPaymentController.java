package com.shopmcp.payment.controller;

import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.dto.request.RefundPaymentRequest;
import com.shopmcp.payment.dto.response.PaymentDto;
import com.shopmcp.payment.service.ChargeOutcome;
import com.shopmcp.payment.service.PaymentService;
import com.shopmcp.payment.service.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/payments")
@Tag(name = "internal")
public class InternalPaymentController {

    static final String PUBLIC_PAYMENT_PATH = "/api/payments/";
    private static final String PAYMENT_ID = "paymentId";

    private final PaymentService paymentService;
    private final RefundService refundService;

    public InternalPaymentController(PaymentService paymentService, RefundService refundService) {
        this.paymentService = paymentService;
        this.refundService = refundService;
    }

    @PostMapping
    @Operation(summary = "Charge an order",
            description = "Idempotent by idempotencyKey. A decline returns 201 with status FAILED.")
    @ApiResponse(responseCode = "201", description = "New payment, SUCCEEDED or FAILED")
    @ApiResponse(responseCode = "200", description = "Replay of the original payment for the same key")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED, MALFORMED_REQUEST or INVALID_PAYMENT_DETAILS")
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED")
    public Mono<ResponseEntity<PaymentDto>> charge(@Valid @RequestBody ChargePaymentRequest request) {
        return paymentService.charge(request).map(InternalPaymentController::toResponse);
    }

    @PostMapping("/{paymentId}/refunds")
    @Operation(summary = "Refund a payment",
            description = "Full refund of a succeeded payment. Idempotent by idempotencyKey.")
    @ApiResponse(responseCode = "200", description = "The refunded payment")
    @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED or MALFORMED_REQUEST")
    @ApiResponse(responseCode = "404", description = "PAYMENT_NOT_FOUND")
    @ApiResponse(responseCode = "409", description = "REFUND_NOT_ALLOWED")
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED")
    public Mono<PaymentDto> refund(@PathVariable String paymentId, @Valid @RequestBody RefundPaymentRequest request) {
        return PathIds.uuid(PAYMENT_ID, paymentId).flatMap(id -> refundService.refund(id, request));
    }

    private static ResponseEntity<PaymentDto> toResponse(ChargeOutcome outcome) {
        if (outcome.created()) {
            return ResponseEntity.created(URI.create(PUBLIC_PAYMENT_PATH + outcome.payment().id()))
                    .body(outcome.payment());
        }
        return ResponseEntity.ok(outcome.payment());
    }
}
