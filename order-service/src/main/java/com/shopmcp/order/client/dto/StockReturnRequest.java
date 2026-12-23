package com.shopmcp.order.client.dto;

import java.util.List;

public record StockReturnRequest(String orderId, List<ReservationItemDto> items) {
}
