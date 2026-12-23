package com.shopmcp.user.repository;

import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreException;
import com.shopmcp.user.entity.FederatedIdentity;
import com.shopmcp.user.repository.support.FirestoreReactive;
import com.shopmcp.user.repository.support.FirestoreValues;
import io.grpc.Status;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class FederatedIdentityRepository {

    static final String COLLECTION = "federated_identities";
    static final String USER_ID = "userId";
    static final String PROVIDER = "provider";
    static final String SUBJECT = "subject";
    static final String EMAIL = "email";
    static final String LINKED_AT = "linkedAt";
    static final String ID_SEPARATOR = ":";

    private final Firestore firestore;

    public FederatedIdentityRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    static String documentId(String provider, String subject) {
        return URLEncoder.encode(provider, StandardCharsets.UTF_8) + ID_SEPARATOR
                + URLEncoder.encode(subject, StandardCharsets.UTF_8);
    }

    public Mono<FederatedIdentity> find(String provider, String subject) {
        return FirestoreReactive.existing(() -> document(provider, subject).get())
                .map(FederatedIdentityRepository::fromSnapshot);
    }

    public Mono<FederatedIdentity> link(FederatedIdentity identity) {
        return FirestoreReactive.mono(() -> document(identity.provider(), identity.subject())
                        .create(toDocument(identity)))
                .thenReturn(identity)
                .onErrorResume(FederatedIdentityRepository::isAlreadyExists,
                        conflict -> find(identity.provider(), identity.subject()));
    }

    private DocumentReference document(String provider, String subject) {
        return collection().document(documentId(provider, subject));
    }

    private CollectionReference collection() {
        return firestore.collection(COLLECTION);
    }

    private static boolean isAlreadyExists(Throwable error) {
        return switch (error) {
            case FirestoreException firestoreError when firestoreError.getStatus() != null ->
                    firestoreError.getStatus().getCode() == Status.Code.ALREADY_EXISTS;
            case ApiException apiError -> apiError.getStatusCode().getCode() == StatusCode.Code.ALREADY_EXISTS;
            default -> false;
        };
    }

    static Map<String, Object> toDocument(FederatedIdentity identity) {
        Map<String, Object> document = new HashMap<>();
        document.put(USER_ID, identity.userId());
        document.put(PROVIDER, identity.provider());
        document.put(SUBJECT, identity.subject());
        document.put(EMAIL, identity.email());
        document.put(LINKED_AT, FirestoreValues.timestamp(identity.linkedAt()));
        return document;
    }

    static FederatedIdentity fromSnapshot(DocumentSnapshot snapshot) {
        return new FederatedIdentity(snapshot.getString(USER_ID),
                snapshot.getString(PROVIDER),
                snapshot.getString(SUBJECT),
                snapshot.getString(EMAIL),
                FirestoreValues.instant(snapshot, LINKED_AT));
    }
}
