package com.shopmcp.cart.dto.response;

public record UnavailableItemDto(String productId, int requested, int available) {
}
