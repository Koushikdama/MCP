package com.shopmcp.order.client.dto;

import java.util.List;

public record CartDto(String userId, List<CartLineDto> items) {

    public CartDto {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }
}
