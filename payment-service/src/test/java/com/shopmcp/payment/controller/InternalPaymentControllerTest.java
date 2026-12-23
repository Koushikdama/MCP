package com.shopmcp.payment.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.payment.PaymentFixtures;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.exception.IdempotencyKeyReusedException;
import com.shopmcp.payment.exception.InvalidPaymentDetailsException;
import com.shopmcp.payment.exception.PaymentNotFoundException;
import com.shopmcp.payment.exception.RefundNotAllowedException;
import com.shopmcp.payment.mapper.PaymentMapper;
import com.shopmcp.payment.service.ChargeOutcome;
import com.shopmcp.payment.service.PaymentService;
import com.shopmcp.payment.service.RefundService;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

@WebFluxTest(controllers = InternalPaymentController.class)
@Import(ControllerTestConfig.class)
class InternalPaymentControllerTest {

    private static final String CHARGE_URI = "/internal/payments";
    private static final String REFUND_URI = "/internal/payments/{paymentId}/refunds";
    private static final String CHARGE_BODY = """
            {"orderId":"7c9e6679-7425-40de-944b-e07fc1f90ae7","userId":"3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
             "amount":2647.00,"currency":"INR","method":"CARD","cardToken":"tok_visa","upiId":null,
             "idempotencyKey":"pay:7c9e6679-7425-40de-944b-e07fc1f90ae7:2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c"}
            """;
    private static final String REFUND_BODY = """
            {"amount":2647.00,"reason":"Order cancelled by customer (USER_REQUESTED)",
             "idempotencyKey":"refund:7c9e6679-7425-40de-944b-e07fc1f90ae7"}
            """;
    private final PaymentMapper mapper = new PaymentMapper();

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private PaymentService paymentService;

    @MockitoBean
    private RefundService refundService;

    @Test
    void newChargeIsCreatedWithLocation() {
        when(paymentService.charge(any())).thenReturn(Mono.just(
                new ChargeOutcome(mapper.toDto(PaymentFixtures.succeededPayment()), true)));

        charge(CHARGE_BODY)
                .expectStatus().isCreated()
                .expectHeader().location("/api/payments/" + PaymentFixtures.PAYMENT_ID)
                .expectBody()
                .jsonPath("$.id").isEqualTo(PaymentFixtures.PAYMENT_ID)
                .jsonPath("$.userId").isEqualTo(PaymentFixtures.USER_A)
                .jsonPath("$.status").isEqualTo("SUCCEEDED")
                .jsonPath("$.providerReference").isEqualTo(PaymentFixtures.CHARGE_REFERENCE)
                .jsonPath("$.failureCode").doesNotExist()
                .jsonPath("$.cardBrand").doesNotExist()
                .jsonPath("$.idempotencyKey").doesNotExist();
    }

    @Test
    void declinedChargeIsStillCreated() {
        when(paymentService.charge(any())).thenReturn(Mono.just(
                new ChargeOutcome(mapper.toDto(PaymentFixtures.failedPayment()), true)));

        charge(CHARGE_BODY.replace("tok_visa", "tok_fail"))
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.status").isEqualTo("FAILED")
                .jsonPath("$.failureCode").isEqualTo("CARD_DECLINED");
    }

    @Test
    void replayIsOkWithoutLocation() {
        when(paymentService.charge(any())).thenReturn(Mono.just(
                new ChargeOutcome(mapper.toDto(PaymentFixtures.succeededPayment()), false)));

        charge(CHARGE_BODY)
                .expectStatus().isOk()
                .expectHeader().doesNotExist(HttpHeaders.LOCATION)
                .expectBody()
                .jsonPath("$.id").isEqualTo(PaymentFixtures.PAYMENT_ID);
    }

    @Test
    void missingAmountIsAValidationFailure() {
        charge(CHARGE_BODY.replace("\"amount\":2647.00,", ""))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("amount");
        verifyNoInteractions(paymentService);
    }

    @Test
    void amountWithThreeDecimalsIsAValidationFailure() {
        charge(CHARGE_BODY.replace("2647.00", "12.345"))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void otherCurrencyIsAValidationFailure() {
        charge(CHARGE_BODY.replace("\"INR\"", "\"USD\""))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("currency");
    }

    @Test
    void unknownMethodIsMalformed() {
        charge(CHARGE_BODY.replace("\"CARD\"", "\"NETBANKING\""))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("MALFORMED_REQUEST");
        verifyNoInteractions(paymentService);
    }

    @Test
    void invalidPaymentDetailsNeverEchoTheToken() {
        when(paymentService.charge(any()))
                .thenReturn(Mono.error(new InvalidPaymentDetailsException(PaymentMethod.CARD)));

        charge(CHARGE_BODY.replace("tok_visa", "4111111111111111"))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("INVALID_PAYMENT_DETAILS")
                .jsonPath("$.detail").isEqualTo("A valid cardToken is required for CARD payments.")
                .jsonPath("$.errors").doesNotExist();
    }

    @Test
    void reusedKeyIsUnprocessable() {
        when(paymentService.charge(any())).thenReturn(Mono.error(IdempotencyKeyReusedException.forPayment()));

        charge(CHARGE_BODY)
                .expectStatus().isEqualTo(422)
                .expectBody()
                .jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void refundReturnsTheRefundedPayment() {
        when(refundService.refund(eq(PaymentFixtures.PAYMENT_ID), any()))
                .thenReturn(Mono.just(mapper.toDto(PaymentFixtures.refundedPayment())));

        refund(PaymentFixtures.PAYMENT_ID, REFUND_BODY)
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("REFUNDED");
    }

    @Test
    void refundNotAllowedIsAConflict() {
        when(refundService.refund(eq(PaymentFixtures.PAYMENT_ID), any())).thenReturn(Mono.error(
                RefundNotAllowedException.amountMismatch(PaymentFixtures.succeededPayment(),
                        new BigDecimal("1000.00"))));

        refund(PaymentFixtures.PAYMENT_ID, REFUND_BODY.replace("2647.00", "1000.00"))
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.code").isEqualTo("REFUND_NOT_ALLOWED")
                .jsonPath("$.detail")
                .isEqualTo("Refund amount 1000.00 must equal the refundable amount 2647.00 (full refunds only).");
    }

    @Test
    void refundOfUnknownPaymentIsNotFound() {
        when(refundService.refund(eq(PaymentFixtures.PAYMENT_ID), any()))
                .thenReturn(Mono.error(new PaymentNotFoundException(PaymentFixtures.PAYMENT_ID)));

        refund(PaymentFixtures.PAYMENT_ID, REFUND_BODY)
                .expectStatus().isNotFound()
                .expectBody()
                .jsonPath("$.code").isEqualTo("PAYMENT_NOT_FOUND");
    }

    @Test
    void refundRequiresAUuidPaymentId() {
        refund("not-a-uuid", REFUND_BODY)
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
        verifyNoInteractions(refundService);
    }

    @Test
    void refundRequiresAReason() {
        refund(PaymentFixtures.PAYMENT_ID, REFUND_BODY.replace("Order cancelled by customer (USER_REQUESTED)", ""))
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("reason");
    }

    private WebTestClient.ResponseSpec charge(String body) {
        return webTestClient.post().uri(CHARGE_URI)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec refund(String paymentId, String body) {
        return webTestClient.post().uri(REFUND_URI, paymentId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
