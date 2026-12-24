package com.shopmcp.order.repository;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.web.PageQuery;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class CouponRepository {

    private final Firestore firestore;

    public CouponRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Boolean> insert(Coupon coupon) {
        DocumentReference reference = CouponDocuments.coupon(firestore, coupon.code());
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference)).map(existing -> {
                    if (existing.exists()) {
                        return false;
                    }
                    transaction.create(reference, CouponDocuments.toDocument(coupon));
                    return true;
                }));
    }

    public Mono<Coupon> updateRules(String code, UnaryOperator<Coupon> change) {
        DocumentReference reference = CouponDocuments.coupon(firestore, code);
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference))
                        .filter(DocumentSnapshot::exists)
                        .map(snapshot -> {
                            Coupon changed = change.apply(CouponDocuments.fromSnapshot(snapshot));
                            transaction.update(reference, CouponDocuments.rules(changed));
                            return changed;
                        }));
    }

    public Mono<Coupon> findByCode(String code) {
        return FirestoreReactive.existing(() -> CouponDocuments.coupon(firestore, code).get())
                .map(CouponDocuments::fromSnapshot);
    }

    public Mono<Long> countUses(String code, String userId) {
        return FirestoreReactive.mono(() -> CouponDocuments.redemption(firestore, code, userId).get())
                .map(CouponDocuments::usedCount);
    }

    public Flux<Coupon> search(Boolean active, PageQuery page) {
        return FirestoreReactive.documents(query(active)
                        .orderBy(CouponDocuments.CREATED_AT, Query.Direction.DESCENDING)
                        .offset(page.offset())
                        .limit(page.size()))
                .map(CouponDocuments::fromSnapshot);
    }

    public Mono<Long> count(Boolean active) {
        return FirestoreReactive.count(query(active));
    }

    private Query query(Boolean active) {
        Query query = firestore.collection(CouponDocuments.COLLECTION);
        return active == null ? query : query.whereEqualTo(CouponDocuments.ACTIVE, active);
    }
}
