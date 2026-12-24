package com.shopmcp.inventory.dto.response;

public record StockCountsResponse(long products, long lowStock, long outOfStock) {
}
