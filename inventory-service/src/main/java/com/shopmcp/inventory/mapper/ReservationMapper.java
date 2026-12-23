package com.shopmcp.inventory.mapper;

import com.shopmcp.inventory.dto.response.ReservationDto;
import com.shopmcp.inventory.dto.response.ReservationItemDto;
import com.shopmcp.inventory.entity.StockReservation;

public final class ReservationMapper {

    private ReservationMapper() {
    }

    public static ReservationDto toDto(StockReservation reservation) {
        return new ReservationDto(reservation.reservationId(), reservation.orderId(), reservation.status(),
                reservation.expiresAt(), reservation.items().stream()
                        .map(item -> new ReservationItemDto(item.productId(), item.quantity()))
                        .toList());
    }
}
