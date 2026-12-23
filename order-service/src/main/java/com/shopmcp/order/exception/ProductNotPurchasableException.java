package com.shopmcp.order.exception;

import com.shopmcp.order.dto.response.UnpurchasableItemResponse;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class ProductNotPurchasableException extends ShopException {

    public static final String CODE = "PRODUCT_NOT_PURCHASABLE";
    public static final String UNPURCHASABLE_ITEMS = "unpurchasableItems";

    public ProductNotPurchasableException(List<UnpurchasableItemResponse> items) {
        super(CODE, HttpStatus.CONFLICT, "Product not purchasable", items.size()
                + " product(s) in your cart can no longer be purchased. Remove them and try again.",
                Map.of(UNPURCHASABLE_ITEMS, List.copyOf(items)));
    }
}
