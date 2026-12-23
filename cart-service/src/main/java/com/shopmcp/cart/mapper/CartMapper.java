package com.shopmcp.cart.mapper;

import com.shopmcp.cart.dto.response.CartDto;
import com.shopmcp.cart.dto.response.CartLineDto;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import java.util.List;

public final class CartMapper {

    private CartMapper() {
    }

    public static CartDto toDto(Cart cart) {
        return new CartDto(cart.userId(), cart.items().stream().map(CartMapper::toLine).toList());
    }

    public static CartDto empty(String userId) {
        return new CartDto(userId, List.of());
    }

    private static CartLineDto toLine(CartItem item) {
        return new CartLineDto(item.productId(), item.quantity(), item.addedAt());
    }
}
