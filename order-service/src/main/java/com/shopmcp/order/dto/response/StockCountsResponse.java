package com.shopmcp.order.dto.response;

public record StockCountsResponse(long products, long lowStock, long outOfStock) {
}
