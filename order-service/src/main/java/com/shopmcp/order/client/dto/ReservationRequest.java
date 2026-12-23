package com.shopmcp.order.client.dto;

import java.util.List;

public record ReservationRequest(String orderId, List<ReservationItemDto> items, int ttlMinutes) {
}
