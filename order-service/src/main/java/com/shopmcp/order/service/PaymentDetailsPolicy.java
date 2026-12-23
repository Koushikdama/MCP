package com.shopmcp.order.service;

import com.shopmcp.order.dto.request.PayOrderRequest;
import com.shopmcp.order.entity.PaymentMethod;
import com.shopmcp.order.exception.InvalidPaymentDetailsException;
import com.shopmcp.order.validation.RequestPatterns;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class PaymentDetailsPolicy {

    private static final Pattern CARD_TOKEN = Pattern.compile(RequestPatterns.CARD_TOKEN);
    private static final Pattern UPI_ID = Pattern.compile(RequestPatterns.UPI_ID);

    public void validate(PayOrderRequest request) {
        if (request.method() == PaymentMethod.CARD && !matches(CARD_TOKEN, request.cardToken())) {
            throw new InvalidPaymentDetailsException("A valid cardToken is required for CARD payments.");
        }
        if (request.method() == PaymentMethod.UPI && !matches(UPI_ID, request.upiId())) {
            throw new InvalidPaymentDetailsException("A valid upiId is required for UPI payments.");
        }
    }

    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }
}
