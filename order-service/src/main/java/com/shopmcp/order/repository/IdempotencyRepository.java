package com.shopmcp.order.repository;

import static com.shopmcp.order.repository.DocumentValues.enumValue;
import static com.shopmcp.order.repository.DocumentValues.instant;
import static com.shopmcp.order.repository.DocumentValues.string;
import static com.shopmcp.order.repository.DocumentValues.timestamp;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.WriteBatch;
import com.shopmcp.order.entity.IdempotencyRecord;
import com.shopmcp.order.entity.IdempotencyScope;
import com.shopmcp.order.entity.IdempotencyStatus;
import com.shopmcp.order.repository.support.FirestoreReactive;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class IdempotencyRepository {

    static final String COLLECTION = "idempotency_records";
    private static final String ID = "id";
    private static final String USER_ID = "userId";
    private static final String SCOPE = "scope";
    private static final String IDEMPOTENCY_KEY = "idempotencyKey";
    private static final String REQUEST_HASH = "requestHash";
    private static final String STATUS = "status";
    private static final String RESPONSE_STATUS = "responseStatus";
    private static final String RESPONSE_BODY = "responseBody";
    private static final String RESOURCE_ID = "resourceId";
    private static final String CREATED_AT = "createdAt";
    private static final String UPDATED_AT = "updatedAt";
    private static final String EXPIRES_AT = "expiresAt";
    private static final int MAX_BATCH_WRITES = 500;

    private final Firestore firestore;

    public IdempotencyRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<ClaimResult> claim(IdempotencyRecord candidate, Instant now, Instant staleBefore) {
        DocumentReference reference = records().document(candidate.id());
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(reference)).map(snapshot -> {
                            if (snapshot.exists()) {
                                IdempotencyRecord existing = fromSnapshot(snapshot);
                                boolean takeOver = existing.isExpired(now)
                                        || (existing.isStaleClaim(staleBefore)
                                        && existing.requestHash().equals(candidate.requestHash()));
                                if (!takeOver) {
                                    return (ClaimResult) new ClaimResult.Existing(existing);
                                }
                            }
                            transaction.set(reference, toDocument(candidate));
                            return new ClaimResult.Acquired(candidate);
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Mono<Void> complete(String recordId, int responseStatus, String responseBody, String resourceId,
                               Instant now) {
        Map<String, Object> changes = new HashMap<>();
        changes.put(STATUS, IdempotencyStatus.COMPLETED.name());
        changes.put(RESPONSE_STATUS, (long) responseStatus);
        changes.put(RESPONSE_BODY, responseBody);
        changes.put(RESOURCE_ID, resourceId);
        changes.put(UPDATED_AT, timestamp(now));
        return FirestoreReactive.mono(() -> records().document(recordId).update(changes)).then();
    }

    public Mono<Void> delete(String recordId) {
        return FirestoreReactive.mono(() -> records().document(recordId).delete()).then();
    }

    public Mono<IdempotencyRecord> findById(String recordId) {
        return FirestoreReactive.existing(() -> records().document(recordId).get()).map(this::fromSnapshot);
    }

    public Mono<Integer> deleteExpired(Instant now, int limit) {
        Query query = records()
                .whereLessThan(EXPIRES_AT, timestamp(now))
                .orderBy(EXPIRES_AT, Query.Direction.ASCENDING)
                .limit(limit);
        return FirestoreReactive.documents(query)
                .map(DocumentSnapshot::getReference)
                .buffer(MAX_BATCH_WRITES)
                .concatMap(this::deleteBatch)
                .reduce(0, Integer::sum);
    }

    private Flux<Integer> deleteBatch(List<DocumentReference> references) {
        WriteBatch batch = firestore.batch();
        references.forEach(batch::delete);
        return FirestoreReactive.mono(batch::commit).map(results -> references.size()).flux();
    }

    private Map<String, Object> toDocument(IdempotencyRecord record) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, record.id());
        document.put(USER_ID, record.userId());
        document.put(SCOPE, record.scope().name());
        document.put(IDEMPOTENCY_KEY, record.idempotencyKey());
        document.put(REQUEST_HASH, record.requestHash());
        document.put(STATUS, record.status().name());
        document.put(RESPONSE_STATUS, record.responseStatus() == null ? null : record.responseStatus().longValue());
        document.put(RESPONSE_BODY, record.responseBody());
        document.put(RESOURCE_ID, record.resourceId());
        document.put(CREATED_AT, timestamp(record.createdAt()));
        document.put(UPDATED_AT, timestamp(record.updatedAt()));
        document.put(EXPIRES_AT, timestamp(record.expiresAt()));
        return document;
    }

    private IdempotencyRecord fromSnapshot(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        Object responseStatus = data.get(RESPONSE_STATUS);
        return new IdempotencyRecord(string(data, ID), string(data, USER_ID),
                enumValue(data, SCOPE, IdempotencyScope.class), string(data, IDEMPOTENCY_KEY),
                string(data, REQUEST_HASH), enumValue(data, STATUS, IdempotencyStatus.class),
                responseStatus instanceof Number number ? number.intValue() : null,
                string(data, RESPONSE_BODY), string(data, RESOURCE_ID), instant(data, CREATED_AT),
                instant(data, UPDATED_AT), instant(data, EXPIRES_AT));
    }

    private CollectionReference records() {
        return firestore.collection(COLLECTION);
    }
}
