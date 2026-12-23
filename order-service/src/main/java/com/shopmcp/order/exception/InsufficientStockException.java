package com.shopmcp.order.exception;

import com.shopmcp.order.dto.response.UnavailableItemResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

public class InsufficientStockException extends ShopException {

    public static final String CODE = "INSUFFICIENT_STOCK";
    public static final String ORDER_ID = "orderId";
    public static final String UNAVAILABLE_ITEMS = "unavailableItems";

    public InsufficientStockException(String orderId, List<UnavailableItemResponse> items) {
        super(CODE, HttpStatus.CONFLICT, "Insufficient stock", detail(items), properties(orderId, items));
    }

    private static String detail(List<UnavailableItemResponse> items) {
        if (items.size() == 1) {
            UnavailableItemResponse item = items.getFirst();
            return "Only " + item.available() + " unit(s) of '" + item.productName() + "' are available.";
        }
        return items.size() + " item(s) in your cart do not have enough stock.";
    }

    private static Map<String, Object> properties(String orderId, List<UnavailableItemResponse> items) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put(ORDER_ID, orderId);
        properties.put(UNAVAILABLE_ITEMS, List.copyOf(items));
        return properties;
    }
}
