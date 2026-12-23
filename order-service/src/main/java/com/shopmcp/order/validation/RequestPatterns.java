package com.shopmcp.order.validation;

public final class RequestPatterns {

    public static final String UUID = "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
    public static final String UUID_MESSAGE = "must be a UUID";
    public static final String CARD_TOKEN = "^tok_[A-Za-z0-9_]{1,60}$";
    public static final String UPI_ID = "^[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}$";
    public static final String TRACKING_NUMBER = "^[A-Za-z0-9-]+$";

    private RequestPatterns() {
    }
}
