package com.shopmcp.inventory.entity;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record StockReservation(String reservationId, String orderId, ReservationStatus status, Instant expiresAt,
                               Instant committedAt, Instant releasedAt, List<ReservationItem> items,
                               Instant createdAt, Instant updatedAt) {

    public StockReservation {
        items = items.stream().sorted(Comparator.comparing(ReservationItem::productId)).toList();
    }

    public static StockReservation newReservation(String reservationId, String orderId, List<ReservationItem> items,
                                                  Instant now, Instant expiresAt) {
        return new StockReservation(reservationId, orderId, ReservationStatus.RESERVED, expiresAt, null, null, items,
                now, now);
    }

    public boolean isActive() {
        return status == ReservationStatus.RESERVED;
    }

    public List<String> productIds() {
        return items.stream().map(ReservationItem::productId).toList();
    }

    public Optional<ReservationItem> item(String productId) {
        return items.stream().filter(item -> item.productId().equals(productId)).findFirst();
    }

    public StockReservation committed(Instant at) {
        return new StockReservation(reservationId, orderId, ReservationStatus.COMMITTED, expiresAt, at, releasedAt,
                items, createdAt, at);
    }

    public StockReservation released(ReservationStatus finalStatus, Instant at) {
        return new StockReservation(reservationId, orderId, finalStatus, expiresAt, committedAt, at, items,
                createdAt, at);
    }
}
