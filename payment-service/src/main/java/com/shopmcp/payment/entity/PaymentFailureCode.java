package com.shopmcp.payment.entity;

public enum PaymentFailureCode {

    CARD_DECLINED("The card was declined by the issuing bank."),
    INSUFFICIENT_FUNDS("The card has insufficient funds."),
    UPI_DECLINED("The UPI payment was declined by the payer's bank.");

    private final String defaultReason;

    PaymentFailureCode(String defaultReason) {
        this.defaultReason = defaultReason;
    }

    public String defaultReason() {
        return defaultReason;
    }
}
