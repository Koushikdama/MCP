package com.shopmcp.notification.exception;

public class DownstreamUnavailableException extends RetryableShopException {

    private static final long RETRY_AFTER_SECONDS = 30;

    public DownstreamUnavailableException(String service, Throwable cause) {
        super(ErrorCode.DOWNSTREAM_UNAVAILABLE.name(), ErrorCode.DOWNSTREAM_UNAVAILABLE.status(),
                ErrorCode.DOWNSTREAM_UNAVAILABLE.title(),
                service + " is temporarily unavailable. Please retry shortly.", RETRY_AFTER_SECONDS, cause);
    }
}
