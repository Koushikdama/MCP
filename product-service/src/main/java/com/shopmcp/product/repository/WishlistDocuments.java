package com.shopmcp.product.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;

final class WishlistDocuments {

    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String PRODUCT_ID = "productId";
    static final String PRODUCT_NAME = "productName";
    static final String ADDED_AT = "addedAt";
    static final String LAST_NOTIFIED_AT = "lastNotifiedAt";

    private WishlistDocuments() {
    }

    static Map<String, Object> toDocument(WishlistItem item) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, item.id());
        document.put(USER_ID, item.userId());
        document.put(PRODUCT_ID, item.productId());
        document.put(PRODUCT_NAME, item.productName());
        document.put(ADDED_AT, FirestoreValues.timestamp(item.addedAt()));
        document.put(LAST_NOTIFIED_AT, FirestoreValues.timestamp(item.lastNotifiedAt()));
        return document;
    }

    static WishlistItem fromSnapshot(DocumentSnapshot snapshot) {
        return new WishlistItem(snapshot.getString(ID),
                snapshot.getString(USER_ID),
                snapshot.getString(PRODUCT_ID),
                snapshot.getString(PRODUCT_NAME),
                FirestoreValues.instant(snapshot, ADDED_AT),
                FirestoreValues.instant(snapshot, LAST_NOTIFIED_AT));
    }
}
