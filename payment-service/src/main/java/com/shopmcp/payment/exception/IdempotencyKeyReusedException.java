package com.shopmcp.payment.exception;

public class IdempotencyKeyReusedException extends ShopException {

    private static final String PAYMENT_DETAIL =
            "This idempotency key was already used for a different payment request.";
    private static final String REFUND_DETAIL =
            "This idempotency key was already used for a refund of a different payment.";

    private IdempotencyKeyReusedException(String detail) {
        super(ErrorCode.IDEMPOTENCY_KEY_REUSED, detail);
    }

    public static IdempotencyKeyReusedException forPayment() {
        return new IdempotencyKeyReusedException(PAYMENT_DETAIL);
    }

    public static IdempotencyKeyReusedException forRefund() {
        return new IdempotencyKeyReusedException(REFUND_DETAIL);
    }
}
