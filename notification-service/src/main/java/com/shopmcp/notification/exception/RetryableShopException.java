package com.shopmcp.notification.exception;

import java.util.Map;
import org.springframework.http.HttpStatus;

public class RetryableShopException extends ShopException {

    private final long retryAfterSeconds;

    public RetryableShopException(ErrorCode errorCode, String detail, long retryAfterSeconds) {
        super(errorCode, detail);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public RetryableShopException(String code, HttpStatus status, String title, String detail,
                                  long retryAfterSeconds, Throwable cause) {
        super(code, status, title, detail, Map.of(), cause);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
