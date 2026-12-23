package com.shopmcp.order.exception;

public class IdempotencyKeyReusedException extends ShopException {

    public IdempotencyKeyReusedException() {
        super(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                "This Idempotency-Key was already used with a different request. Use a new key.");
    }
}
