package com.shopmcp.cart.exception;

import com.shopmcp.cart.dto.response.UnavailableItemDto;
import java.util.List;
import java.util.Map;

public class InsufficientStockException extends ShopException {

    public static final String UNAVAILABLE_ITEMS = "unavailableItems";
    private static final CartErrorCode CODE = CartErrorCode.INSUFFICIENT_STOCK;

    public InsufficientStockException(String productName, UnavailableItemDto unavailableItem) {
        super(CODE.name(), CODE.status(), CODE.title(),
                "Only " + unavailableItem.available() + " unit(s) of '" + productName + "' are available.",
                Map.of(UNAVAILABLE_ITEMS, List.of(unavailableItem)));
    }
}
