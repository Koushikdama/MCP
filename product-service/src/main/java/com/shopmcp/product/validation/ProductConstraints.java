package com.shopmcp.product.validation;

public final class ProductConstraints {

    public static final String SKU_PATTERN = "^[A-Za-z0-9][A-Za-z0-9_-]{1,63}$";
    public static final String SLUG_PATTERN = "^[a-z0-9]+(?:-[a-z0-9]+)*$";
    public static final String PRODUCT_SORT_PATTERN = "^(createdAt|updatedAt|name|price)(,(asc|desc))?$";
    public static final String MIN_PRICE = "1.00";
    public static final String MAX_PRICE = "9999999.99";
    public static final String MIN_FILTER_PRICE = "0.00";
    public static final int PRICE_INTEGER_DIGITS = 7;
    public static final int FILTER_PRICE_INTEGER_DIGITS = 10;
    public static final int PRICE_FRACTION_DIGITS = 2;
    public static final int PRODUCT_NAME_MIN = 2;
    public static final int PRODUCT_NAME_MAX = 200;
    public static final int DESCRIPTION_MAX = 5000;
    public static final int BRAND_MAX = 100;
    public static final int MAX_INITIAL_STOCK = 100_000;
    public static final int MAX_LOW_STOCK_THRESHOLD = 10_000;
    public static final int MAX_ATTRIBUTES = 20;
    public static final int ATTRIBUTE_NAME_MAX = 50;
    public static final int ATTRIBUTE_VALUE_MAX = 100;
    public static final int REASON_MAX = 500;
    public static final int CATEGORY_NAME_MAX = 100;
    public static final int CATEGORY_SLUG_MAX = 120;
    public static final int CATEGORY_DESCRIPTION_MAX = 500;
    public static final int DISPLAY_ORDER_MAX = 9999;
    public static final int QUERY_MIN = 2;
    public static final int QUERY_MAX = 100;
    public static final int PAGE_SIZE_MAX = 100;
    public static final int BATCH_MAX = 100;
    public static final int ALT_TEXT_MAX = 255;

    public static final int RATING_MIN = 1;
    public static final int RATING_MAX = 5;
    public static final int REVIEW_TITLE_MAX = 100;
    public static final int REVIEW_COMMENT_MAX = 2000;

    private ProductConstraints() {
    }
}
