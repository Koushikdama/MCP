package com.shopmcp.payment.exception;

import com.shopmcp.payment.entity.Payment;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;

public class RefundNotAllowedException extends ShopException {

    public static final String CODE = "REFUND_NOT_ALLOWED";
    private static final String TITLE = "Refund not allowed";

    private RefundNotAllowedException(String detail) {
        super(CODE, HttpStatus.CONFLICT, TITLE, detail);
    }

    public static RefundNotAllowedException notSucceeded(Payment payment) {
        return new RefundNotAllowedException("Payment " + payment.id() + " is " + payment.status()
                + ". Only SUCCEEDED payments can be refunded.");
    }

    public static RefundNotAllowedException amountTooHigh(Payment payment, BigDecimal requested) {
        return new RefundNotAllowedException("Refund amount " + requested.toPlainString()
                + " exceeds the refundable amount " + payment.refundableAmount().toPlainString()
                + ".");
    }

    public static RefundNotAllowedException alreadyRefunded(Payment payment) {
        return new RefundNotAllowedException("Payment " + payment.id() + " has already been refunded.");
    }
}
