package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.repository.support.FirestoreReactive;
import com.shopmcp.inventory.repository.support.FirestoreValues;
import java.time.Instant;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class StockReservationRepository {

    private final Firestore firestore;

    public StockReservationRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<StockReservation> findByOrderId(String orderId) {
        return FirestoreReactive.existing(() -> firestore.collection(FirestoreCollections.STOCK_RESERVATIONS)
                        .document(orderId).get())
                .map(StockReservationDocuments::fromSnapshot);
    }

    public Mono<StockReservation> findByReservationId(String reservationId) {
        Query query = firestore.collection(FirestoreCollections.STOCK_RESERVATIONS)
                .whereEqualTo(StockReservationDocuments.RESERVATION_ID, reservationId)
                .limit(1);
        return FirestoreReactive.documents(query).next().map(StockReservationDocuments::fromSnapshot);
    }

    public Flux<StockReservation> findExpirable(Instant cutoff, int limit) {
        Query query = firestore.collection(FirestoreCollections.STOCK_RESERVATIONS)
                .whereEqualTo(StockReservationDocuments.STATUS, ReservationStatus.RESERVED.name())
                .whereLessThan(StockReservationDocuments.EXPIRES_AT, FirestoreValues.timestamp(cutoff))
                .orderBy(StockReservationDocuments.EXPIRES_AT)
                .limit(limit);
        return FirestoreReactive.documents(query).map(StockReservationDocuments::fromSnapshot);
    }
}
