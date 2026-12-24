package com.shopmcp.order.client.dto;

import java.util.List;

public record StockReturnRequest(String orderId, String returnId, List<ReservationItemDto> items) {
}
