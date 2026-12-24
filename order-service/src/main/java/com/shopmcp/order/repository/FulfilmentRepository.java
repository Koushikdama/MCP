package com.shopmcp.order.repository;

import com.google.cloud.firestore.AggregateField;
import com.google.cloud.firestore.AggregateQuerySnapshot;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.order.entity.Fulfilment;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.util.Money;
import com.shopmcp.order.web.PageQuery;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class FulfilmentRepository {

    static final String COLLECTION = "fulfilments";
    private static final AggregateField.SumAggregateField LINE_TOTAL_SUM =
            AggregateField.sum(OrderFields.LINE_TOTAL_MINOR);
    private static final AggregateField.SumAggregateField QUANTITY_SUM = AggregateField.sum(OrderFields.QUANTITY);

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
        Query query = newestFirst(criteria)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(mapper::fromSnapshot);
    }

    public Mono<Long> countMatching(FulfilmentSearchCriteria criteria) {
        return FirestoreReactive.count(newestFirst(criteria));
    }

    public Mono<SalesTotals> totals(FulfilmentSearchCriteria criteria) {
        return FirestoreReactive.mono(() -> searchQuery(criteria)
                        .aggregate(AggregateField.count(), LINE_TOTAL_SUM, QUANTITY_SUM).get())
                .map(result -> new SalesTotals(result.getCount(), sum(result, QUANTITY_SUM),
                        Money.fromMinorUnits(sum(result, LINE_TOTAL_SUM))));
    }

    public Mono<Fulfilment> findDelivered(String userId, String productId) {
        Query query = fulfilments()
                .whereEqualTo(OrderFields.USER_ID, userId)
                .whereEqualTo(OrderFields.PRODUCT_ID, productId);
        return FirestoreReactive.documents(query)
                .map(mapper::fromSnapshot)
                .filter(fulfilment -> fulfilment.deliveredAt() != null)
                .next();
    }

    private static long sum(AggregateQuerySnapshot result, AggregateField field) {
        return result.get(field) instanceof Number number ? number.longValue() : 0L;
    }

    private Query newestFirst(FulfilmentSearchCriteria criteria) {
        return searchQuery(criteria).orderBy(OrderFields.PLACED_AT, Query.Direction.DESCENDING);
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
