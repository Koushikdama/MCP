package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.inventory.entity.MovementReferenceType;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.entity.StockMovementType;
import com.shopmcp.inventory.repository.support.FirestoreValues;
import java.util.LinkedHashMap;
import java.util.Map;

final class StockMovementDocuments {

    static final String ID = "id";
    static final String PRODUCT_ID = "productId";
    static final String VENDOR_ID = "vendorId";
    static final String TYPE = "type";
    static final String QUANTITY_DELTA = "quantityDelta";
    static final String RESERVED_DELTA = "reservedDelta";
    static final String AVAILABLE_AFTER = "availableAfter";
    static final String RESERVED_AFTER = "reservedAfter";
    static final String REFERENCE_TYPE = "referenceType";
    static final String REFERENCE_ID = "referenceId";
    static final String NOTE = "note";
    static final String PERFORMED_BY = "performedBy";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private StockMovementDocuments() {
    }

    static Map<String, Object> toDocument(StockMovement movement) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put(ID, movement.id());
        document.put(PRODUCT_ID, movement.productId());
        document.put(VENDOR_ID, movement.vendorId());
        document.put(TYPE, movement.type().name());
        document.put(QUANTITY_DELTA, movement.quantityDelta());
        document.put(RESERVED_DELTA, movement.reservedDelta());
        document.put(AVAILABLE_AFTER, movement.availableAfter());
        document.put(RESERVED_AFTER, movement.reservedAfter());
        document.put(REFERENCE_TYPE, movement.referenceType().name());
        document.put(REFERENCE_ID, movement.referenceId());
        document.put(NOTE, movement.note());
        document.put(PERFORMED_BY, movement.performedBy());
        document.put(CREATED_AT, FirestoreValues.timestamp(movement.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(movement.createdAt()));
        return document;
    }

    static StockMovement fromSnapshot(DocumentSnapshot snapshot) {
        return new StockMovement(snapshot.getString(ID), snapshot.getString(PRODUCT_ID),
                snapshot.getString(VENDOR_ID),
                FirestoreValues.enumValue(snapshot, TYPE, StockMovementType.class),
                FirestoreValues.integer(snapshot, QUANTITY_DELTA),
                FirestoreValues.integer(snapshot, RESERVED_DELTA),
                FirestoreValues.integer(snapshot, AVAILABLE_AFTER),
                FirestoreValues.integer(snapshot, RESERVED_AFTER),
                FirestoreValues.enumValue(snapshot, REFERENCE_TYPE, MovementReferenceType.class),
                snapshot.getString(REFERENCE_ID),
                snapshot.getString(NOTE),
                snapshot.getString(PERFORMED_BY),
                FirestoreValues.instant(snapshot, CREATED_AT));
    }
}
