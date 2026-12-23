package com.shopmcp.payment.client.dto;

import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.PaymentFailureCode;

public record ChargeResult(
        boolean approved,
        String providerReference,
        CardBrand cardBrand,
        String cardLast4,
        PaymentFailureCode failureCode,
        String failureReason) {

    public static ChargeResult approved(String providerReference, CardBrand cardBrand, String cardLast4) {
        return new ChargeResult(true, providerReference, cardBrand, cardLast4, null, null);
    }

    public static ChargeResult declined(String providerReference, PaymentFailureCode failureCode) {
        return new ChargeResult(false, providerReference, null, null, failureCode, failureCode.defaultReason());
    }
}
