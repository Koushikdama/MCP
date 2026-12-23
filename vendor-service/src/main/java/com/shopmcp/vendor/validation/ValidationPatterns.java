package com.shopmcp.vendor.validation;

public final class ValidationPatterns {

    public static final String UUID = "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
    public static final String UUID_MESSAGE = "must be a UUID";
    public static final String STORE_NAME = "^[\\p{L}0-9][\\p{L}0-9 &'.,-]*$";
    public static final String STORE_NAME_MESSAGE = "contains unsupported characters";
    public static final String PHONE = "^\\+91[6-9][0-9]{9}$";
    public static final String PHONE_MESSAGE = "must be +91 followed by a 10-digit mobile number";
    public static final String GSTIN = "^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$";
    public static final String GSTIN_MESSAGE = "must be a valid 15-character GSTIN";
    public static final String POSTAL_CODE = "^[1-9][0-9]{5}$";
    public static final String POSTAL_CODE_MESSAGE = "must be a 6-digit Indian PIN code";

    public static final int STORE_NAME_MIN = 3;
    public static final int STORE_NAME_MAX = 100;
    public static final int DESCRIPTION_MAX = 1000;
    public static final int EMAIL_MAX = 254;
    public static final int ADDRESS_LINE_MAX = 120;
    public static final int CITY_MAX = 60;
    public static final int STATE_MAX = 60;
    public static final int REASON_MIN = 5;
    public static final int REASON_MAX = 500;
    public static final int SEARCH_MAX = 100;
    public static final int BATCH_MAX = 100;

    private ValidationPatterns() {
    }
}
