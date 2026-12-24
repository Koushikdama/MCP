package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.inventory.entity.ReservationItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.repository.support.FirestoreValues;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

final class StockReservationDocuments {

    static final String ID = "id";
    static final String RESERVATION_ID = "reservationId";
    static final String ORDER_ID = "orderId";
    static final String STATUS = "status";
    static final String EXPIRES_AT = "expiresAt";
    static final String COMMITTED_AT = "committedAt";
    static final String RELEASED_AT = "releasedAt";
    static final String ITEMS = "items";
    static final String ITEM_PRODUCT_ID = "productId";
    static final String ITEM_QUANTITY = "quantity";
    static final String RETURNED_QUANTITIES = "returnedQuantities";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private StockReservationDocuments() {
    }

    static Map<String, Object> toDocument(StockReservation reservation) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put(ID, reservation.orderId());
        document.put(RESERVATION_ID, reservation.reservationId());
        document.put(ORDER_ID, reservation.orderId());
        document.put(STATUS, reservation.status().name());
        document.put(EXPIRES_AT, FirestoreValues.timestamp(reservation.expiresAt()));
        document.put(COMMITTED_AT, FirestoreValues.timestamp(reservation.committedAt()));
        document.put(RELEASED_AT, FirestoreValues.timestamp(reservation.releasedAt()));
        document.put(ITEMS, reservation.items().stream().map(StockReservationDocuments::toItemDocument).toList());
        document.put(RETURNED_QUANTITIES, reservation.returnedQuantities());
        document.put(CREATED_AT, FirestoreValues.timestamp(reservation.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(reservation.updatedAt()));
        return document;
    }

    static StockReservation fromSnapshot(DocumentSnapshot snapshot) {
        return new StockReservation(snapshot.getString(RESERVATION_ID), snapshot.getString(ORDER_ID),
                FirestoreValues.enumValue(snapshot, STATUS, ReservationStatus.class),
                FirestoreValues.instant(snapshot, EXPIRES_AT),
                FirestoreValues.instant(snapshot, COMMITTED_AT),
                FirestoreValues.instant(snapshot, RELEASED_AT),
                items(snapshot),
                returnedQuantities(snapshot),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }

    private static Map<String, Object> toItemDocument(ReservationItem item) {
        return Map.of(ITEM_PRODUCT_ID, item.productId(), ITEM_QUANTITY, item.quantity());
    }

    private static List<ReservationItem> items(DocumentSnapshot snapshot) {
        if (!(snapshot.get(ITEMS) instanceof List<?> values)) {
            return List.of();
        }
        return values.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .map(StockReservationDocuments::toItem)
                .toList();
    }

    private static Map<String, Integer> returnedQuantities(DocumentSnapshot snapshot) {
        if (!(snapshot.get(RETURNED_QUANTITIES) instanceof Map<?, ?> values)) {
            return Map.of();
        }
        return values.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(entry -> String.valueOf(entry.getKey()),
                        entry -> Math.toIntExact(((Number) entry.getValue()).longValue())));
    }

    private static ReservationItem toItem(Map<?, ?> value) {
        Number quantity = (Number) value.get(ITEM_QUANTITY);
        return new ReservationItem(String.valueOf(value.get(ITEM_PRODUCT_ID)), Math.toIntExact(quantity.longValue()));
    }
}
