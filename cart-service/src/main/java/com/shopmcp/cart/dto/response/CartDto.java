package com.shopmcp.cart.dto.response;

import java.util.List;

public record CartDto(String userId, List<CartLineDto> items) {

    public CartDto {
        items = List.copyOf(items);
    }
}
