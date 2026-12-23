package com.shopmcp.inventory.dto.response;

public record UnavailableItemDto(String productId, int requested, int available) {
}
