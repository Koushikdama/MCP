package com.shopmcp.order.client;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.order.client.dto.ChargeRequest;
import com.shopmcp.order.client.dto.RefundRequest;
import com.shopmcp.order.entity.PaymentMethod;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.InvalidPaymentDetailsException;
import com.shopmcp.order.exception.RefundNotAllowedException;
import com.shopmcp.order.support.TestData;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class PaymentClientTest extends WireMockClientTest {

    private static final String ORDER_ID = "7c1f3a5e-2b4d-4e6f-8a0b-1c2d3e4f5a6b";
    private static final String PAYMENTS = "/internal/payments";
    private static final String REFUNDS = PAYMENTS + "/" + TestData.PAYMENT_ID + "/refunds";
    private static final ChargeRequest CHARGE = new ChargeRequest(ORDER_ID, TestData.USER_ID,
            new BigDecimal("2647.00"), "INR", PaymentMethod.CARD, "tok_visa", null, "pay:" + ORDER_ID + ":k");
    private static final RefundRequest REFUND = new RefundRequest(new BigDecimal("2647.00"), "Customer cancelled",
            "refund:" + ORDER_ID);

    private PaymentClient client;

    @BeforeEach
    void setUp() {
        client = new PaymentClient(factory, urls, guard, properties);
    }

    @Test
    void chargesAndReadsTheOutcome() {
        SERVER.stubFor(post(urlEqualTo(PAYMENTS)).willReturn(json(201, payment("SUCCEEDED"))));

        StepVerifier.create(client.charge(CHARGE))
                .assertNext(payment -> {
                    assertThat(payment.status()).isEqualTo(PaymentStatusSnapshot.SUCCEEDED);
                    assertThat(payment.amount()).isEqualByComparingTo("2647.00");
                })
                .verifyComplete();

        SERVER.verify(postRequestedFor(urlEqualTo(PAYMENTS)).withRequestBody(equalToJson("""
                {"orderId":"%s","userId":"%s","amount":2647.00,"currency":"INR","method":"CARD",
                 "cardToken":"tok_visa","idempotencyKey":"pay:%s:k"}
                """.formatted(ORDER_ID, TestData.USER_ID, ORDER_ID), true, true)));
    }

    @Test
    void declineIsAnOrdinaryResponse() {
        SERVER.stubFor(post(urlEqualTo(PAYMENTS)).willReturn(json(201, payment("FAILED"))));

        StepVerifier.create(client.charge(CHARGE))
                .assertNext(payment -> assertThat(payment.status()).isEqualTo(PaymentStatusSnapshot.FAILED))
                .verifyComplete();
    }

    @Test
    void badRequestIsInvalidPaymentDetails() {
        SERVER.stubFor(post(urlEqualTo(PAYMENTS)).willReturn(problem(400, "VALIDATION_FAILED")));

        StepVerifier.create(client.charge(CHARGE))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(InvalidPaymentDetailsException.class);
                    assertThat(error.getMessage()).isEqualTo("VALIDATION_FAILED detail");
                })
                .verify();
    }

    @Test
    void chargeIsNeverRetried() {
        SERVER.stubFor(post(urlEqualTo(PAYMENTS)).willReturn(status(503)));

        StepVerifier.create(client.charge(CHARGE))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(1, postRequestedFor(urlEqualTo(PAYMENTS)));
    }

    @Test
    void slowChargeTimesOut() {
        SERVER.stubFor(post(urlEqualTo(PAYMENTS)).willReturn(json(201, payment("SUCCEEDED")).withFixedDelay(1500)));

        StepVerifier.create(client.charge(CHARGE))
                .expectError(DownstreamTimeoutException.class)
                .verify();
        SERVER.verify(1, postRequestedFor(urlEqualTo(PAYMENTS)));
    }

    @Test
    void refundConflictIsNotAllowed() {
        SERVER.stubFor(post(urlEqualTo(REFUNDS)).willReturn(problem(409, "REFUND_NOT_ALLOWED")));

        StepVerifier.create(client.refund(TestData.PAYMENT_ID, REFUND))
                .expectError(RefundNotAllowedException.class)
                .verify();
    }

    @Test
    void refundIsRetriedOnTransientFailure() {
        SERVER.stubFor(post(urlEqualTo(REFUNDS)).willReturn(status(502)));

        StepVerifier.create(client.refund(TestData.PAYMENT_ID, REFUND))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(3, postRequestedFor(urlEqualTo(REFUNDS)));
    }

    @Test
    void refundServerErrorIsUnavailable() {
        SERVER.stubFor(post(urlEqualTo(REFUNDS)).willReturn(status(500)));

        StepVerifier.create(client.refund(TestData.PAYMENT_ID, REFUND))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void refundReturnsThePayment() {
        SERVER.stubFor(post(urlEqualTo(REFUNDS)).willReturn(json(payment("REFUNDED"))));

        StepVerifier.create(client.refund(TestData.PAYMENT_ID, REFUND))
                .assertNext(payment -> assertThat(payment.status()).isEqualTo(PaymentStatusSnapshot.REFUNDED))
                .verifyComplete();
    }

    private static String payment(String status) {
        return """
                {"id":"%s","orderId":"%s","userId":"%s","amount":2647.00,"currency":"INR","method":"CARD",
                 "status":"%s","failureCode":null,"failureReason":null,"providerReference":"MOCK-1",
                 "createdAt":"2026-10-14T10:15:30Z"}
                """.formatted(TestData.PAYMENT_ID, ORDER_ID, TestData.USER_ID, status);
    }
}
