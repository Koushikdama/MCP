package com.shopmcp.order.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.web.PageQuery;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class FulfilmentRepository {

    static final String COLLECTION = "fulfilments";

    private final Firestore firestore;
    private final FulfilmentDocumentMapper mapper;

    public FulfilmentRepository(Firestore firestore, FulfilmentDocumentMapper mapper) {
        this.firestore = firestore;
        this.mapper = mapper;
    }

    public Mono<Fulfilment> findById(String fulfilmentId) {
        return FirestoreReactive.existing(() -> fulfilments().document(fulfilmentId).get())
                .map(mapper::fromSnapshot);
    }

    public Flux<Fulfilment> search(FulfilmentSearchCriteria criteria, PageQuery page) {
        Query query = searchQuery(criteria)
                .orderBy(OrderFields.PLACED_AT, Query.Direction.DESCENDING)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(mapper::fromSnapshot);
    }

    public Mono<Long> countMatching(FulfilmentSearchCriteria criteria) {
        return FirestoreReactive.count(searchQuery(criteria));
    }

    private Query searchQuery(FulfilmentSearchCriteria criteria) {
        Query query = fulfilments();
        if (criteria.vendorId() != null) {
            query = query.whereEqualTo(OrderFields.VENDOR_ID, criteria.vendorId());
        }
        if (criteria.orderId() != null) {
            query = query.whereEqualTo(OrderFields.ORDER_ID, criteria.orderId());
        }
        if (criteria.status() != null) {
            query = query.whereEqualTo(OrderFields.STATUS, criteria.status().name());
        }
        if (criteria.from() != null) {
            query = query.whereGreaterThanOrEqualTo(OrderFields.PLACED_AT, DocumentValues.timestamp(criteria.from()));
        }
        if (criteria.to() != null) {
            query = query.whereLessThan(OrderFields.PLACED_AT, DocumentValues.timestamp(criteria.to()));
        }
        return query;
    }

    private CollectionReference fulfilments() {
        return firestore.collection(COLLECTION);
    }
}
