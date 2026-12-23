package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.repository.support.FirestoreValues;
import java.util.LinkedHashMap;
import java.util.Map;

final class InventoryItemDocuments {

    static final String ID = "id";
    static final String PRODUCT_ID = "productId";
    static final String VENDOR_ID = "vendorId";
    static final String AVAILABLE_QUANTITY = "availableQuantity";
    static final String RESERVED_QUANTITY = "reservedQuantity";
    static final String LOW_STOCK_THRESHOLD = "lowStockThreshold";
    static final String LOW_STOCK_NOTIFIED = "lowStockNotified";
    static final String LOW_STOCK = "lowStock";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private InventoryItemDocuments() {
    }

    static Map<String, Object> toDocument(InventoryItem item) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put(ID, item.productId());
        document.put(PRODUCT_ID, item.productId());
        document.put(VENDOR_ID, item.vendorId());
        document.put(AVAILABLE_QUANTITY, item.availableQuantity());
        document.put(RESERVED_QUANTITY, item.reservedQuantity());
        document.put(LOW_STOCK_THRESHOLD, item.lowStockThreshold());
        document.put(LOW_STOCK_NOTIFIED, item.lowStockNotified());
        document.put(LOW_STOCK, item.isLowStock());
        document.put(CREATED_AT, FirestoreValues.timestamp(item.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(item.updatedAt()));
        return document;
    }

    static InventoryItem fromSnapshot(DocumentSnapshot snapshot) {
        return new InventoryItem(snapshot.getString(PRODUCT_ID), snapshot.getString(VENDOR_ID),
                FirestoreValues.integer(snapshot, AVAILABLE_QUANTITY),
                FirestoreValues.integer(snapshot, RESERVED_QUANTITY),
                FirestoreValues.integer(snapshot, LOW_STOCK_THRESHOLD),
                FirestoreValues.bool(snapshot, LOW_STOCK_NOTIFIED),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }
}
