package com.shopmcp.order.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.order.entity.SupportQuery;
import com.shopmcp.order.exception.SupportQueryNotFoundException;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.web.PageQuery;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class SupportQueryRepository {

    private final Firestore firestore;

    public SupportQueryRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<SupportQuery> insert(SupportQuery query) {
        return FirestoreReactive.mono(() -> queries().document(query.id())
                        .create(SupportQueryDocuments.toDocument(query)))
                .thenReturn(query);
    }

    public Mono<SupportQuery> findById(String queryId) {
        return FirestoreReactive.existing(() -> queries().document(queryId).get())
                .map(SupportQueryDocuments::fromSnapshot);
    }

    public Mono<SupportQuery> update(String queryId, UnaryOperator<SupportQuery> change) {
        DocumentReference reference = queries().document(queryId);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reference)).map(snapshot -> {
                            if (!snapshot.exists()) {
                                throw new SupportQueryNotFoundException(queryId);
                            }
                            SupportQuery changed = change.apply(SupportQueryDocuments.fromSnapshot(snapshot));
                            transaction.set(reference, SupportQueryDocuments.toDocument(changed));
                            return changed;
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Flux<SupportQuery> search(SupportSearchCriteria criteria, PageQuery page) {
        return FirestoreReactive.documents(query(criteria)
                        .orderBy(SupportQueryDocuments.CREATED_AT, Query.Direction.DESCENDING)
                        .offset(page.offset())
                        .limit(page.size()))
                .map(SupportQueryDocuments::fromSnapshot);
    }

    public Mono<Long> count(SupportSearchCriteria criteria) {
        return FirestoreReactive.count(query(criteria));
    }

    private Query query(SupportSearchCriteria criteria) {
        Query query = queries();
        if (criteria.userId() != null) {
            query = query.whereEqualTo(SupportQueryDocuments.USER_ID, criteria.userId());
        }
        if (criteria.type() != null) {
            query = query.whereEqualTo(SupportQueryDocuments.TYPE, criteria.type().name());
        }
        return criteria.status() == null ? query
                : query.whereEqualTo(SupportQueryDocuments.STATUS, criteria.status().name());
    }

    private CollectionReference queries() {
        return firestore.collection(SupportQueryDocuments.COLLECTION);
    }
}
