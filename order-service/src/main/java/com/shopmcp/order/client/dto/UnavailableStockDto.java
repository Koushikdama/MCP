package com.shopmcp.order.client.dto;

public record UnavailableStockDto(String productId, int requested, int available) {
}
