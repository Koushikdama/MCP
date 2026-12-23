package com.shopmcp.order.exception;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class PaymentDeclinedException extends ShopException implements FinalOutcome {

    public static final String CODE = "PAYMENT_DECLINED";
    public static final String PAYMENT_ID = "paymentId";
    public static final String FAILURE_CODE = "failureCode";
    public static final String FAILURE_REASON = "failureReason";

    public PaymentDeclinedException(String paymentId, String failureCode, String failureReason, String detail) {
        super(CODE, HttpStatus.PAYMENT_REQUIRED, "Payment declined", detail,
                properties(paymentId, failureCode, failureReason));
    }

    private static Map<String, Object> properties(String paymentId, String failureCode, String failureReason) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put(PAYMENT_ID, paymentId);
        if (failureCode != null) {
            properties.put(FAILURE_CODE, failureCode);
        }
        if (failureReason != null) {
            properties.put(FAILURE_REASON, failureReason);
        }
        return properties;
    }

    @Override
    public boolean isFinal() {
        return true;
    }
}
