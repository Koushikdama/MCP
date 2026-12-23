package com.shopmcp.cart.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record CartResponse(
        List<CartItemResponse> items,
        int itemCount,
        int totalQuantity,
        BigDecimal subtotal,
        String currency,
        boolean hasIssues,
        Instant updatedAt) {

    public CartResponse {
        items = List.copyOf(items);
    }
}
