package com.shopmcp.order.dto.response;

public record UnavailableItemResponse(String productId, String productName, int requested, int available) {
}
