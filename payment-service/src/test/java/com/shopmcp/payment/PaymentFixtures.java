package com.shopmcp.payment;

import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.dto.request.RefundPaymentRequest;
import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.entity.Refund;
import java.math.BigDecimal;
import java.time.Instant;

public final class PaymentFixtures {

    public static final String USER_A = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    public static final String USER_B = "8d4e2f1a-6b3c-4d5e-a7f8-9b0c1d2e3f4a";
    public static final String ORDER_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    public static final String PAYMENT_ID = "4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d";
    public static final String OTHER_PAYMENT_ID = "5f6e7d8c-1b2a-4c3d-9e8f-7a6b5c4d3e2f";
    public static final String REFUND_ID = "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b";
    public static final String PAY_KEY = "pay:" + ORDER_ID + ":2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c";
    public static final String REFUND_KEY = "refund:" + ORDER_ID;
    public static final String REFUND_REASON = "Order cancelled by customer (USER_REQUESTED)";
    public static final BigDecimal AMOUNT = new BigDecimal("2647.00");
    public static final BigDecimal ZERO = new BigDecimal("0.00");
    public static final Instant CREATED_AT = Instant.parse("2026-10-14T10:16:02Z");
    public static final Instant REFUNDED_AT = Instant.parse("2026-10-14T11:02:40Z");
    public static final String CHARGE_REFERENCE = "MOCK-8F3K2L";
    public static final String REFUND_REFERENCE = "MOCKRF-4N9TXB";
    public static final String INR = "INR";

    private PaymentFixtures() {
    }

    public static ChargePaymentRequest cardRequest(String cardToken) {
        return new ChargePaymentRequest(ORDER_ID, USER_A, AMOUNT, INR, PaymentMethod.CARD, cardToken, null, PAY_KEY);
    }

    public static ChargePaymentRequest upiRequest(String upiId) {
        return new ChargePaymentRequest(ORDER_ID, USER_A, AMOUNT, INR, PaymentMethod.UPI, "tok_visa", upiId,
                PAY_KEY);
    }

    public static RefundPaymentRequest refundRequest(BigDecimal amount) {
        return new RefundPaymentRequest(amount, REFUND_REASON, REFUND_KEY);
    }

    public static Payment succeededPayment() {
        return new Payment(PAYMENT_ID, ORDER_ID, USER_A, AMOUNT, INR, PaymentMethod.CARD, PaymentStatus.SUCCEEDED,
                null, null, CHARGE_REFERENCE, CardBrand.VISA, "4242", null, PAY_KEY, ZERO, null, CREATED_AT,
                CREATED_AT, 0L);
    }

    public static Payment failedPayment() {
        return new Payment(PAYMENT_ID, ORDER_ID, USER_A, AMOUNT, INR, PaymentMethod.CARD, PaymentStatus.FAILED,
                PaymentFailureCode.CARD_DECLINED, PaymentFailureCode.CARD_DECLINED.defaultReason(), CHARGE_REFERENCE,
                null, null, null, PAY_KEY, ZERO, null, CREATED_AT, CREATED_AT, 0L);
    }

    public static Payment refundedPayment() {
        return succeededPayment().refunded(AMOUNT, REFUNDED_AT);
    }

    public static Refund refund(String paymentId) {
        return new Refund(REFUND_ID, paymentId, AMOUNT, REFUND_REASON, REFUND_KEY, REFUND_REFERENCE, REFUNDED_AT);
    }
}
