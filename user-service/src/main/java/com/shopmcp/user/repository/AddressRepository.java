package com.shopmcp.user.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.user.entity.Address;
import com.shopmcp.user.entity.AddressLabel;
import com.shopmcp.user.repository.support.FirestoreReactive;
import com.shopmcp.user.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class AddressRepository {

    static final String COLLECTION = "addresses";
    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String LABEL = "label";
    static final String FULL_NAME = "fullName";
    static final String PHONE = "phone";
    static final String LINE1 = "line1";
    static final String LINE2 = "line2";
    static final String CITY = "city";
    static final String STATE = "state";
    static final String POSTAL_CODE = "postalCode";
    static final String COUNTRY = "country";
    static final String IS_DEFAULT = "isDefault";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public AddressRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Flux<Address> findAllByUserId(String userId) {
        if (!DocumentIds.isValid(userId)) {
            return Flux.empty();
        }
        return FirestoreReactive.documents(ordered(userId)).map(AddressRepository::fromSnapshot);
    }

    public Mono<List<Address>> findAllByUserId(Tx tx, String userId) {
        return FirestoreReactive.mono(() -> tx.transaction().get(ordered(userId)))
                .map(snapshot -> snapshot.getDocuments().stream().map(AddressRepository::fromSnapshot).toList());
    }

    public Mono<Address> findByIdAndUserId(String addressId, String userId) {
        if (!DocumentIds.isValid(addressId) || !DocumentIds.isValid(userId)) {
            return Mono.empty();
        }
        return FirestoreReactive.existing(() -> document(userId, addressId).get())
                .map(AddressRepository::fromSnapshot);
    }

    public void save(Tx tx, Address address) {
        tx.transaction().set(document(address.userId(), address.id()), toDocument(address));
    }

    public void delete(Tx tx, Address address) {
        tx.transaction().delete(document(address.userId(), address.id()));
    }

    private Query ordered(String userId) {
        return collection(userId)
                .orderBy(IS_DEFAULT, Query.Direction.DESCENDING)
                .orderBy(CREATED_AT, Query.Direction.DESCENDING);
    }

    private CollectionReference collection(String userId) {
        return firestore.collection(UserRepository.COLLECTION).document(userId).collection(COLLECTION);
    }

    private DocumentReference document(String userId, String addressId) {
        return collection(userId).document(addressId);
    }

    static Map<String, Object> toDocument(Address address) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, address.id());
        document.put(USER_ID, address.userId());
        document.put(LABEL, address.label().name());
        document.put(FULL_NAME, address.fullName());
        document.put(PHONE, address.phone());
        document.put(LINE1, address.line1());
        document.put(LINE2, address.line2());
        document.put(CITY, address.city());
        document.put(STATE, address.state());
        document.put(POSTAL_CODE, address.postalCode());
        document.put(COUNTRY, address.country());
        document.put(IS_DEFAULT, address.defaultAddress());
        document.put(CREATED_AT, FirestoreValues.timestamp(address.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(address.updatedAt()));
        return document;
    }

    static Address fromSnapshot(DocumentSnapshot snapshot) {
        return new Address(snapshot.getId(),
                snapshot.getString(USER_ID),
                FirestoreValues.enumValue(snapshot, LABEL, AddressLabel.class),
                snapshot.getString(FULL_NAME),
                snapshot.getString(PHONE),
                snapshot.getString(LINE1),
                snapshot.getString(LINE2),
                snapshot.getString(CITY),
                snapshot.getString(STATE),
                snapshot.getString(POSTAL_CODE),
                snapshot.getString(COUNTRY),
                FirestoreValues.bool(snapshot, IS_DEFAULT),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }
}
