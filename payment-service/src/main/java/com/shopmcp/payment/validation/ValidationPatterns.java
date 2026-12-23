package com.shopmcp.payment.validation;

public final class ValidationPatterns {

    public static final String UUID =
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
    public static final String CARD_TOKEN = "^tok_[A-Za-z0-9_]{1,60}$";
    public static final String UPI_ID = "^[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}$";
    public static final String PAYMENT_SORT = "^(createdAt|amount)(,(asc|desc))?$";
    public static final int AMOUNT_INTEGER_DIGITS = 10;
    public static final int AMOUNT_FRACTION_DIGITS = 2;
    public static final int IDEMPOTENCY_KEY_MAX_LENGTH = 100;
    public static final int REASON_MAX_LENGTH = 255;

    private ValidationPatterns() {
    }
}
