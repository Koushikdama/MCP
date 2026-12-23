package com.shopmcp.notification.exception;

import java.util.Map;

public class DownstreamTimeoutException extends ShopException {

    public DownstreamTimeoutException(String service, Throwable cause) {
        super(ErrorCode.DOWNSTREAM_TIMEOUT.name(), ErrorCode.DOWNSTREAM_TIMEOUT.status(),
                ErrorCode.DOWNSTREAM_TIMEOUT.title(), service + " did not respond in time.", Map.of(), cause);
    }
}
