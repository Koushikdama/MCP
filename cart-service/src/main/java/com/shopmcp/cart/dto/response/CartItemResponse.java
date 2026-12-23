package com.shopmcp.cart.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record CartItemResponse(
        String productId,
        String name,
        String sku,
        String primaryImageUrl,
        BigDecimal unitPrice,
        String currency,
        int quantity,
        BigDecimal lineTotal,
        Boolean purchasable,
        Integer availableQuantity,
        Boolean inStock,
        List<CartItemIssue> issues) {

    public CartItemResponse {
        issues = List.copyOf(issues);
    }
}
