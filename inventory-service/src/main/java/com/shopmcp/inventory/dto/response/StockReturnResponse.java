package com.shopmcp.inventory.dto.response;

public record StockReturnResponse(String orderId, int returnedItems) {
}
