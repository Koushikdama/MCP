package com.shopmcp.payment.service;

import com.shopmcp.payment.dto.request.ChargePaymentRequest;
import com.shopmcp.payment.exception.InvalidPaymentDetailsException;
import com.shopmcp.payment.validation.ValidationPatterns;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class PaymentDetailsValidator {

    private static final Pattern CARD_TOKEN = Pattern.compile(ValidationPatterns.CARD_TOKEN);
    private static final Pattern UPI_ID = Pattern.compile(ValidationPatterns.UPI_ID);

    public void validate(ChargePaymentRequest request) {
        boolean valid = switch (request.method()) {
            case CARD -> matches(CARD_TOKEN, request.cardToken());
            case UPI -> matches(UPI_ID, request.upiId());
        };
        if (!valid) {
            throw new InvalidPaymentDetailsException(request.method());
        }
    }

    private static boolean matches(Pattern pattern, String value) {
        return value != null && pattern.matcher(value).matches();
    }
}
