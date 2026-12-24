package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.inventory.dto.request.MovementFilter;
import com.shopmcp.inventory.entity.StockMovement;
import com.shopmcp.inventory.repository.support.FirestoreReactive;
import com.shopmcp.inventory.repository.support.FirestoreValues;
import com.shopmcp.inventory.web.PageQuery;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class StockMovementRepository {

    private final Firestore firestore;

    public StockMovementRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Flux<StockMovement> find(String productId, String vendorId, MovementFilter filter, PageQuery page) {
        Query query = newestFirst(productId, vendorId, filter)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(StockMovementDocuments::fromSnapshot);
    }

    public Mono<Long> count(String productId, String vendorId, MovementFilter filter) {
        return FirestoreReactive.count(newestFirst(productId, vendorId, filter));
    }

    private Query newestFirst(String productId, String vendorId, MovementFilter filter) {
        return filtered(productId, vendorId, filter)
                .orderBy(StockMovementDocuments.CREATED_AT, Query.Direction.DESCENDING);
    }

    private Query filtered(String productId, String vendorId, MovementFilter filter) {
        Query query = firestore.collection(FirestoreCollections.STOCK_MOVEMENTS)
                .whereEqualTo(StockMovementDocuments.PRODUCT_ID, productId);
        if (vendorId != null) {
            query = query.whereEqualTo(StockMovementDocuments.VENDOR_ID, vendorId);
        }
        if (filter.type() != null) {
            query = query.whereEqualTo(StockMovementDocuments.TYPE, filter.type().name());
        }
        if (filter.from() != null) {
            query = query.whereGreaterThanOrEqualTo(StockMovementDocuments.CREATED_AT,
                    FirestoreValues.timestamp(filter.from()));
        }
        if (filter.to() != null) {
            query = query.whereLessThan(StockMovementDocuments.CREATED_AT, FirestoreValues.timestamp(filter.to()));
        }
        return query;
    }
}
