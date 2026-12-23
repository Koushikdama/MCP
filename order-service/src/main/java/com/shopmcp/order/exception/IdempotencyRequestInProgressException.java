package com.shopmcp.order.exception;

public class IdempotencyRequestInProgressException extends RetryableShopException {

    public static final long RETRY_AFTER_SECONDS = 1;

    public IdempotencyRequestInProgressException() {
        super(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS,
                "A request with this Idempotency-Key is still being processed.", RETRY_AFTER_SECONDS);
    }
}
