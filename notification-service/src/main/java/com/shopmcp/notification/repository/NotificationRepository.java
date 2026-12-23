package com.shopmcp.notification.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.notification.entity.Notification;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.repository.support.FirestoreReactive;
import com.shopmcp.notification.repository.support.FirestoreValues;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class NotificationRepository {

    public static final String COLLECTION = "notifications";
    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String TYPE = "type";
    static final String TITLE = "title";
    static final String MESSAGE = "message";
    static final String REFERENCE_TYPE = "referenceType";
    static final String REFERENCE_ID = "referenceId";
    static final String READ = "read";
    static final String READ_AT = "readAt";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public NotificationRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Integer> saveAll(List<Notification> notifications) {
        return FirestoreBatches.write(firestore, notifications,
                (batch, notification) -> batch.create(collection().document(notification.id()),
                        toDocument(notification)));
    }

    public Flux<Notification> findInbox(String userId, boolean unreadOnly, int offset, int limit) {
        Query page = inbox(userId, unreadOnly)
                .orderBy(CREATED_AT, Query.Direction.DESCENDING)
                .offset(offset)
                .limit(limit);
        return FirestoreReactive.documents(page).map(this::fromSnapshot);
    }

    public Mono<Long> countInbox(String userId, boolean unreadOnly) {
        return FirestoreReactive.count(inbox(userId, unreadOnly));
    }

    public Mono<Notification> markRead(String id, String userId, Instant readAt) {
        DocumentReference reference = collection().document(id);
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference))
                        .filter(DocumentSnapshot::exists)
                        .map(this::fromSnapshot)
                        .filter(notification -> notification.belongsTo(userId))
                        .map(notification -> {
                            if (notification.read()) {
                                return notification;
                            }
                            transaction.update(reference, readFields(readAt));
                            return notification.markRead(readAt);
                        }));
    }

    public Mono<Integer> markAllRead(String userId, Instant readAt) {
        Query unread = inbox(userId, true)
                .whereLessThanOrEqualTo(CREATED_AT, FirestoreValues.timestamp(readAt))
                .orderBy(CREATED_AT, Query.Direction.DESCENDING)
                .limit(FirestoreBatches.MAX_WRITES_PER_BATCH);
        return Mono.defer(() -> markBatchRead(unread, readAt))
                .repeat()
                .takeUntil(updated -> updated < FirestoreBatches.MAX_WRITES_PER_BATCH)
                .reduce(0, Integer::sum);
    }

    public Mono<Integer> deleteReadCreatedBefore(Instant cutoff, int limit) {
        Query expired = collection()
                .whereEqualTo(READ, true)
                .whereLessThan(CREATED_AT, FirestoreValues.timestamp(cutoff))
                .limit(limit);
        return FirestoreReactive.documents(expired)
                .map(DocumentSnapshot::getReference)
                .collectList()
                .flatMap(references -> FirestoreBatches.write(firestore, references,
                        (batch, reference) -> batch.delete(reference)));
    }

    private Mono<Integer> markBatchRead(Query unread, Instant readAt) {
        Map<String, Object> fields = readFields(readAt);
        return FirestoreReactive.documents(unread)
                .map(DocumentSnapshot::getReference)
                .collectList()
                .flatMap(references -> FirestoreBatches.write(firestore, references,
                        (batch, reference) -> batch.update(reference, fields)));
    }

    private Query inbox(String userId, boolean unreadOnly) {
        Query query = collection().whereEqualTo(USER_ID, userId);
        return unreadOnly ? query.whereEqualTo(READ, false) : query;
    }

    private CollectionReference collection() {
        return firestore.collection(COLLECTION);
    }

    private static Map<String, Object> readFields(Instant readAt) {
        return Map.of(READ, true,
                READ_AT, FirestoreValues.timestamp(readAt),
                UPDATED_AT, FirestoreValues.timestamp(readAt));
    }

    private Map<String, Object> toDocument(Notification notification) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, notification.id());
        document.put(USER_ID, notification.userId());
        document.put(TYPE, notification.type().name());
        document.put(TITLE, notification.title());
        document.put(MESSAGE, notification.message());
        document.put(REFERENCE_TYPE, notification.referenceType());
        document.put(REFERENCE_ID, notification.referenceId());
        document.put(READ, notification.read());
        document.put(READ_AT, FirestoreValues.timestamp(notification.readAt()));
        document.put(CREATED_AT, FirestoreValues.timestamp(notification.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(
                notification.readAt() == null ? notification.createdAt() : notification.readAt()));
        return document;
    }

    private Notification fromSnapshot(DocumentSnapshot snapshot) {
        return new Notification(snapshot.getId(),
                snapshot.getString(USER_ID),
                FirestoreValues.enumValue(snapshot, TYPE, NotificationType.class),
                snapshot.getString(TITLE),
                snapshot.getString(MESSAGE),
                snapshot.getString(REFERENCE_TYPE),
                snapshot.getString(REFERENCE_ID),
                FirestoreValues.bool(snapshot, READ),
                FirestoreValues.instant(snapshot, READ_AT),
                FirestoreValues.instant(snapshot, CREATED_AT));
    }
}
