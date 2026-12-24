package com.shopmcp.product.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.FieldPath;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.product.entity.WishlistItem;
import com.shopmcp.product.exception.WishlistFullException;
import com.shopmcp.product.repository.support.FirestoreReactive;
import com.shopmcp.product.repository.support.FirestoreValues;
import com.shopmcp.product.web.PageQuery;
import java.time.Instant;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class WishlistRepository {

    static final String COLLECTION = "wishlist_items";

    private final Firestore firestore;

    public WishlistRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Boolean> add(WishlistItem item, int maxItems) {
        DocumentReference reference = items().document(item.id());
        Query owned = items().whereEqualTo(WishlistDocuments.USER_ID, item.userId());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reference)).flatMap(existing -> {
                            if (existing.exists()) {
                                return Mono.just(false);
                            }
                            return FirestoreReactive.mono(() -> transaction.get(owned.count())).map(result -> {
                                if (result.getCount() >= maxItems) {
                                    throw new WishlistFullException(maxItems);
                                }
                                transaction.create(reference, WishlistDocuments.toDocument(item));
                                return true;
                            });
                        }))
                .onErrorResume(FirestoreErrors::isAlreadyExists, error -> Mono.just(false))
                .onErrorMap(FirestoreErrors::unwrap);
    }

    public Mono<WishlistItem> findById(String itemId) {
        return FirestoreReactive.existing(() -> items().document(itemId).get())
                .map(WishlistDocuments::fromSnapshot);
    }

    public Mono<Void> delete(String itemId) {
        return FirestoreReactive.mono(() -> items().document(itemId).delete()).then();
    }

    public Flux<WishlistItem> findByUser(String userId, PageQuery page) {
        Query query = items().whereEqualTo(WishlistDocuments.USER_ID, userId)
                .orderBy(WishlistDocuments.ADDED_AT, Query.Direction.DESCENDING)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(WishlistDocuments::fromSnapshot);
    }

    public Mono<Long> countByUser(String userId) {
        return FirestoreReactive.count(items().whereEqualTo(WishlistDocuments.USER_ID, userId));
    }

    public Flux<WishlistItem> findByProduct(String productId, String afterItemId, int limit) {
        Query query = items().whereEqualTo(WishlistDocuments.PRODUCT_ID, productId)
                .orderBy(FieldPath.documentId());
        Query page = afterItemId == null ? query : query.startAfter(afterItemId);
        return FirestoreReactive.documents(page.limit(limit)).map(WishlistDocuments::fromSnapshot);
    }

    public Mono<Boolean> claimNotification(String itemId, Instant notifiedBefore, Instant now) {
        DocumentReference reference = items().document(itemId);
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference)).map(snapshot -> {
                    boolean due = snapshot.exists()
                            && WishlistDocuments.fromSnapshot(snapshot).isNotifiable(notifiedBefore);
                    if (due) {
                        transaction.update(reference, WishlistDocuments.LAST_NOTIFIED_AT,
                                FirestoreValues.timestamp(now));
                    }
                    return due;
                }));
    }

    public Mono<Void> releaseNotification(WishlistItem item, Instant claimedAt) {
        DocumentReference reference = items().document(item.id());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reference)).map(snapshot -> {
                            boolean held = snapshot.exists()
                                    && claimedAt.equals(WishlistDocuments.fromSnapshot(snapshot).lastNotifiedAt());
                            if (held) {
                                transaction.update(reference, WishlistDocuments.LAST_NOTIFIED_AT,
                                        FirestoreValues.timestamp(item.lastNotifiedAt()));
                            }
                            return held;
                        }))
                .then();
    }

    private CollectionReference items() {
        return firestore.collection(COLLECTION);
    }
}
