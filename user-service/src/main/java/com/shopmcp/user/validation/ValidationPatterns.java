package com.shopmcp.user.validation;

public final class ValidationPatterns {

    public static final String PHONE = "^\\+?[1-9]\\d{9,14}$";
    public static final String COUNTRY = "^[A-Z]{2}$";
    public static final String PIN_CODE_IN = "^[1-9][0-9]{5}$";
    public static final String ROLE_NAME = "^[A-Z][A-Z0-9_]{2,39}$";
    public static final String INDIA = "IN";
    public static final String FEDERATED_PROVIDER = "^google\\.com$";

    private ValidationPatterns() {
    }
}
