package com.shopmcp.order.exception;

import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class OrderExpiredException extends ShopException implements FinalOutcome {

    public static final String CODE = "ORDER_EXPIRED";
    public static final String EXPIRES_AT = "expiresAt";
    private static final String TITLE = "Order expired";

    private final boolean refunded;

    private OrderExpiredException(Instant expiresAt, String detail, boolean refunded) {
        super(CODE, HttpStatus.CONFLICT, TITLE, detail, Map.of(EXPIRES_AT, expiresAt.toString()));
        this.refunded = refunded;
    }

    public static OrderExpiredException beforePayment(Instant expiresAt) {
        return new OrderExpiredException(expiresAt,
                "The payment window for this order closed at " + expiresAt + ".", false);
    }

    public static OrderExpiredException afterRefund(Instant expiresAt) {
        return new OrderExpiredException(expiresAt,
                "The stock reservation expired before the payment completed. The payment has been refunded.", true);
    }

    @Override
    public boolean isFinal() {
        return refunded;
    }
}
