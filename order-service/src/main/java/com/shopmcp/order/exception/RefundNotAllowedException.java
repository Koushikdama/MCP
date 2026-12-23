package com.shopmcp.order.exception;

public class RefundNotAllowedException extends ShopException {

    public RefundNotAllowedException(String paymentId) {
        super(ErrorCode.INTERNAL_ERROR, "Payment " + paymentId + " could not be refunded.");
    }
}
