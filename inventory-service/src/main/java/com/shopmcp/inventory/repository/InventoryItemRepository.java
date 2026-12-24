package com.shopmcp.inventory.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.repository.support.FirestoreReactive;
import com.shopmcp.inventory.web.PageQuery;
import com.shopmcp.inventory.web.SortQuery;
import java.util.Collection;
import java.util.function.Function;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class InventoryItemRepository {

    private final Firestore firestore;

    public InventoryItemRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<InventoryItem> findByProductId(String productId) {
        return FirestoreReactive.existing(() -> collection().document(productId).get())
                .map(InventoryItemDocuments::fromSnapshot);
    }

    public Flux<InventoryItem> findByProductIds(Collection<String> productIds) {
        if (productIds.isEmpty()) {
            return Flux.empty();
        }
        DocumentReference[] references = productIds.stream()
                .map(collection()::document)
                .toArray(DocumentReference[]::new);
        return FirestoreReactive.mono(() -> firestore.getAll(references))
                .flatMapIterable(Function.identity())
                .filter(DocumentSnapshot::exists)
                .map(InventoryItemDocuments::fromSnapshot);
    }

    public Flux<InventoryItem> find(InventoryFilter filter, SortQuery sort, PageQuery page) {
        Query query = filtered(filter)
                .orderBy(sort.field(), sort.descending() ? Query.Direction.DESCENDING : Query.Direction.ASCENDING)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(InventoryItemDocuments::fromSnapshot);
    }

    public Mono<Long> count(InventoryFilter filter) {
        return FirestoreReactive.count(filtered(filter));
    }

    public Mono<Long> countOutOfStock(String vendorId) {
        return FirestoreReactive.count(filtered(new InventoryFilter(vendorId, false))
                .whereEqualTo(InventoryItemDocuments.AVAILABLE_QUANTITY, 0));
    }

    private Query filtered(InventoryFilter filter) {
        Query query = collection();
        if (filter.vendorId() != null) {
            query = query.whereEqualTo(InventoryItemDocuments.VENDOR_ID, filter.vendorId());
        }
        if (filter.lowStockOnly()) {
            query = query.whereEqualTo(InventoryItemDocuments.LOW_STOCK, true);
        }
        return query;
    }

    private CollectionReference collection() {
        return firestore.collection(FirestoreCollections.INVENTORY_ITEMS);
    }
}
