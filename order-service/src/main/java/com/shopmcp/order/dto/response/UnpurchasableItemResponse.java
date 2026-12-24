package com.shopmcp.order.dto.response;

public record UnpurchasableItemResponse(String productId, String reason) {

    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String NOT_PURCHASABLE = "NOT_PURCHASABLE";
    public static final String OWN_PRODUCT = "OWN_PRODUCT";
}
