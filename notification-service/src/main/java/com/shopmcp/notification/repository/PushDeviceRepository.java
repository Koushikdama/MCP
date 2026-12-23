package com.shopmcp.notification.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.notification.entity.PushDevice;
import com.shopmcp.notification.entity.PushPlatform;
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
public class PushDeviceRepository {

    public static final String COLLECTION = "push_devices";
    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String TOKEN = "token";
    static final String PLATFORM = "platform";
    static final String CREATED_AT = "createdAt";
    static final String LAST_SEEN_AT = "lastSeenAt";
    static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public PushDeviceRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<PushDevice> findById(String id) {
        return FirestoreReactive.existing(() -> collection().document(id).get()).map(this::fromSnapshot);
    }

    public Mono<PushDevice> save(PushDevice device) {
        return FirestoreReactive.mono(() -> collection().document(device.id()).set(toDocument(device)))
                .thenReturn(device);
    }

    public Flux<PushDevice> findByUserId(String userId) {
        Query devices = collection()
                .whereEqualTo(USER_ID, userId)
                .orderBy(LAST_SEEN_AT, Query.Direction.DESCENDING);
        return FirestoreReactive.documents(devices).map(this::fromSnapshot);
    }

    public Mono<Boolean> deleteOwned(String id, String userId) {
        DocumentReference reference = collection().document(id);
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference))
                        .map(snapshot -> {
                            boolean owned = snapshot.exists() && userId.equals(snapshot.getString(USER_ID));
                            if (owned) {
                                transaction.delete(reference);
                            }
                            return owned;
                        }));
    }

    public Mono<Integer> deleteByIds(List<String> ids) {
        return FirestoreBatches.write(firestore, ids, (batch, id) -> batch.delete(collection().document(id)));
    }

    public Mono<Integer> deleteSeenBefore(Instant cutoff, int limit) {
        Query stale = collection()
                .whereLessThan(LAST_SEEN_AT, FirestoreValues.timestamp(cutoff))
                .limit(limit);
        return FirestoreReactive.documents(stale)
                .map(DocumentSnapshot::getReference)
                .collectList()
                .flatMap(references -> FirestoreBatches.write(firestore, references,
                        (batch, reference) -> batch.delete(reference)));
    }

    private CollectionReference collection() {
        return firestore.collection(COLLECTION);
    }

    private Map<String, Object> toDocument(PushDevice device) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, device.id());
        document.put(USER_ID, device.userId());
        document.put(TOKEN, device.token());
        document.put(PLATFORM, device.platform().name());
        document.put(CREATED_AT, FirestoreValues.timestamp(device.createdAt()));
        document.put(LAST_SEEN_AT, FirestoreValues.timestamp(device.lastSeenAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(device.lastSeenAt()));
        return document;
    }

    private PushDevice fromSnapshot(DocumentSnapshot snapshot) {
        return new PushDevice(snapshot.getId(),
                snapshot.getString(USER_ID),
                snapshot.getString(TOKEN),
                FirestoreValues.enumValue(snapshot, PLATFORM, PushPlatform.class),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, LAST_SEEN_AT));
    }
}
