package com.shopmcp.inventory.dto.response;

import com.shopmcp.inventory.entity.ReservationStatus;
import java.time.Instant;
import java.util.List;

public record ReservationDto(String reservationId, String orderId, ReservationStatus status, Instant expiresAt,
                             List<ReservationItemDto> items) {

    public ReservationDto {
        items = List.copyOf(items);
    }
}
