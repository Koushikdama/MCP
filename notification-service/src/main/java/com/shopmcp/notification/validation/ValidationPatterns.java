package com.shopmcp.notification.validation;

public final class ValidationPatterns {

    public static final String UUID = "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
    public static final String UUID_MESSAGE = "must be a UUID";
    public static final String REFERENCE_TYPE = "^[A-Z_]+$";
    public static final String BOOLEAN = "^(?i)(true|false)$";
    public static final String BOOLEAN_MESSAGE = "must be true or false";
    public static final String PUSH_TOKEN = "^[A-Za-z0-9._:\\-]+$";
    public static final String PUSH_TOKEN_MESSAGE = "must be an FCM registration token";
    public static final String DEVICE_ID = "^[0-9a-f]{64}$";
    public static final String DEVICE_ID_MESSAGE = "must be a device id";

    private ValidationPatterns() {
    }
}
