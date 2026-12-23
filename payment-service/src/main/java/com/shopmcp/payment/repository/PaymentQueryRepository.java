package com.shopmcp.payment.repository;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.repository.support.FirestoreReactive;
import com.shopmcp.payment.repository.support.FirestoreValues;
import com.shopmcp.payment.web.PageQuery;
import com.shopmcp.payment.web.SortQuery;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class PaymentQueryRepository {

    public static final String SORT_CREATED_AT = "createdAt";
    public static final String SORT_AMOUNT = "amount";
    private static final Map<String, String> SORT_FIELDS = Map.of(
            SORT_CREATED_AT, PaymentDocuments.CREATED_AT,
            SORT_AMOUNT, PaymentDocuments.AMOUNT_MINOR);

    private final Firestore firestore;

    public PaymentQueryRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Flux<Payment> search(PaymentSearchCriteria criteria, SortQuery sort, PageQuery page) {
        Query query = filtered(criteria)
                .orderBy(documentField(sort.field()), sort.descending()
                        ? Query.Direction.DESCENDING
                        : Query.Direction.ASCENDING)
                .offset(page.offset())
                .limit(page.size());
        return FirestoreReactive.documents(query).map(PaymentDocuments::fromSnapshot);
    }

    public Mono<Long> count(PaymentSearchCriteria criteria) {
        return FirestoreReactive.count(filtered(criteria));
    }

    private Query filtered(PaymentSearchCriteria criteria) {
        Query query = firestore.collection(PaymentDocuments.COLLECTION);
        if (criteria.status() != null) {
            query = query.whereEqualTo(PaymentDocuments.STATUS, criteria.status().name());
        }
        if (criteria.orderId() != null) {
            query = query.whereEqualTo(PaymentDocuments.ORDER_ID, criteria.orderId());
        }
        if (criteria.userId() != null) {
            query = query.whereEqualTo(PaymentDocuments.USER_ID, criteria.userId());
        }
        if (criteria.from() != null) {
            query = query.whereGreaterThanOrEqualTo(PaymentDocuments.CREATED_AT,
                    FirestoreValues.timestamp(criteria.from()));
        }
        if (criteria.to() != null) {
            query = query.whereLessThan(PaymentDocuments.CREATED_AT, FirestoreValues.timestamp(criteria.to()));
        }
        return query;
    }

    private static String documentField(String sortField) {
        String field = SORT_FIELDS.get(sortField);
        if (field == null) {
            throw new IllegalArgumentException("Unsupported sort field " + sortField);
        }
        return field;
    }
}
