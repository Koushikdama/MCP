package com.shopmcp.order.client.dto;

import java.time.Instant;
import java.util.List;

public record ReservationDto(String reservationId, String orderId, String status, Instant expiresAt,
                             List<ReservationItemDto> items) {
}
