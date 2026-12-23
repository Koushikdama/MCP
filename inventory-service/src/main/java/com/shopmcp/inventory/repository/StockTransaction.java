package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockReservation;
import com.shopmcp.inventory.repository.support.FirestoreReactive;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import reactor.core.publisher.Mono;

public class StockTransaction {

    private final Firestore firestore;
    private final Transaction transaction;

    StockTransaction(Firestore firestore, Transaction transaction) {
        this.firestore = firestore;
        this.transaction = transaction;
    }

    public Mono<InventoryItem> findItem(String productId) {
        return FirestoreReactive.existing(() -> transaction.get(item(productId)))
                .map(InventoryItemDocuments::fromSnapshot);
    }

    public Mono<Map<String, InventoryItem>> findItems(Collection<String> productIds) {
        return readAll(productIds.stream().map(this::item).toList())
                .map(snapshots -> snapshots.stream()
                        .map(InventoryItemDocuments::fromSnapshot)
                        .collect(Collectors.toUnmodifiableMap(InventoryItem::productId, Function.identity())));
    }

    public Mono<StockReservation> findReservation(String orderId) {
        return FirestoreReactive.existing(() -> transaction.get(reservation(orderId)))
                .map(StockReservationDocuments::fromSnapshot);
    }

    public Mono<Set<String>> findExistingMovementIds(Collection<String> movementIds) {
        return readAll(movementIds.stream().map(this::movement).toList())
                .map(snapshots -> snapshots.stream()
                        .map(DocumentSnapshot::getId)
                        .collect(Collectors.toUnmodifiableSet()));
    }

    public void createItem(InventoryItem item) {
        transaction.create(item(item.productId()), InventoryItemDocuments.toDocument(item));
    }

    public void saveItem(InventoryItem item) {
        transaction.set(item(item.productId()), InventoryItemDocuments.toDocument(item));
    }

    public void createReservation(StockReservation reservation) {
        transaction.create(reservation(reservation.orderId()), StockReservationDocuments.toDocument(reservation));
    }

    public void saveReservation(StockReservation reservation) {
        transaction.set(reservation(reservation.orderId()), StockReservationDocuments.toDocument(reservation));
    }

    public void createMovement(StockMovement movement) {
        transaction.create(movement(movement.id()), StockMovementDocuments.toDocument(movement));
    }

    private Mono<List<DocumentSnapshot>> readAll(List<DocumentReference> references) {
        if (references.isEmpty()) {
            return Mono.just(List.of());
        }
        DocumentReference[] array = references.toArray(DocumentReference[]::new);
        return FirestoreReactive.mono(() -> transaction.getAll(array))
                .map(snapshots -> snapshots.stream().filter(DocumentSnapshot::exists).toList());
    }

    private DocumentReference item(String productId) {
        return firestore.collection(FirestoreCollections.INVENTORY_ITEMS).document(productId);
    }

    private DocumentReference reservation(String orderId) {
        return firestore.collection(FirestoreCollections.STOCK_RESERVATIONS).document(orderId);
    }

    private DocumentReference movement(String movementId) {
        return firestore.collection(FirestoreCollections.STOCK_MOVEMENTS).document(movementId);
    }
}
