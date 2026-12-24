package com.shopmcp.user.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.repository.support.FirestoreReactive;
import com.shopmcp.user.repository.support.FirestoreValues;
import com.shopmcp.user.security.SystemRole;
import com.shopmcp.user.util.SearchTokens;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class UserRepository {

    static final String COLLECTION = "users";
    static final String ID = "id";
    static final String EMAIL = "email";
    static final String FIRST_NAME = "firstName";
    static final String LAST_NAME = "lastName";
    static final String PHONE = "phone";
    static final String STATUS = "status";
    static final String ROLES = "roles";
    static final String LAST_LOGIN_AT = "lastLoginAt";
    static final String CLAIMS_STALE = "claimsStale";
    static final String ADDRESS_COUNT = "addressCount";
    static final String SEARCH_TOKENS = "searchTokens";
    static final String ROLE_SEARCH_TOKENS = "roleSearchTokens";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String ROLE_TOKEN_SEPARATOR = ":";

    private final Firestore firestore;

    public UserRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    private static String roleSearchToken(String role, String token) {
        return role + ROLE_TOKEN_SEPARATOR + token;
    }

    public Mono<User> findById(String id) {
        if (!DocumentIds.isValid(id)) {
            return Mono.empty();
        }
        return FirestoreReactive.existing(() -> document(id).get()).map(UserRepository::fromSnapshot);
    }

    public Mono<User> findById(Tx tx, String id) {
        if (!DocumentIds.isValid(id)) {
            return Mono.empty();
        }
        return FirestoreReactive.existing(() -> tx.transaction().get(document(id)))
                .map(UserRepository::fromSnapshot);
    }

    public void create(Tx tx, User user) {
        tx.transaction().create(document(user.id()), toDocument(user));
    }

    public void save(Tx tx, User user) {
        tx.transaction().set(document(user.id()), toDocument(user));
    }

    public Mono<Void> create(User user) {
        return FirestoreReactive.mono(() -> document(user.id()).create(toDocument(user))).then();
    }

    public Mono<Void> markClaimsStale(String id, boolean stale) {
        return FirestoreReactive.mono(() -> document(id).update(CLAIMS_STALE, stale)).then();
    }

    public Mono<Void> recordLogin(String id, Instant at) {
        return FirestoreReactive.mono(() -> document(id).update(LAST_LOGIN_AT, FirestoreValues.timestamp(at)))
                .then();
    }

    public Flux<User> search(UserQuery query) {
        Query ordered = filtered(query)
                .orderBy(query.sortField(), query.descending() ? Query.Direction.DESCENDING : Query.Direction.ASCENDING)
                .offset(query.offset())
                .limit(query.limit());
        return FirestoreReactive.documents(ordered).map(UserRepository::fromSnapshot);
    }

    public Mono<Long> count(UserQuery query) {
        return FirestoreReactive.count(filtered(query));
    }

    public Flux<User> findActiveAdmins() {
        return FirestoreReactive.documents(activeAdmins().orderBy(CREATED_AT)).map(UserRepository::fromSnapshot);
    }

    public Mono<Boolean> existsActiveAdmin() {
        return FirestoreReactive.documents(activeAdmins().limit(1)).hasElements();
    }

    public Mono<Integer> countActiveAdmins(Tx tx) {
        return FirestoreReactive.mono(() -> tx.transaction().get(activeAdmins())).map(snapshot -> snapshot.size());
    }

    public Flux<User> findByRole(String role) {
        return FirestoreReactive.documents(collection().whereArrayContains(ROLES, role))
                .map(UserRepository::fromSnapshot);
    }

    public Mono<Long> countByRole(String role) {
        return FirestoreReactive.count(collection().whereArrayContains(ROLES, role));
    }

    public Mono<Long> countByRole(Tx tx, String role) {
        return FirestoreReactive.mono(() -> tx.transaction().get(collection().whereArrayContains(ROLES, role).count()))
                .map(snapshot -> snapshot.getCount());
    }

    private Query activeAdmins() {
        return collection()
                .whereEqualTo(STATUS, UserStatus.ACTIVE.name())
                .whereArrayContains(ROLES, SystemRole.ADMIN.name());
    }

    private Query filtered(UserQuery query) {
        Query base = collection();
        if (query.status() != null) {
            base = base.whereEqualTo(STATUS, query.status().name());
        }
        if (query.createdFrom() != null) {
            base = base.whereGreaterThanOrEqualTo(CREATED_AT, FirestoreValues.timestamp(query.createdFrom()));
        }
        if (query.createdTo() != null) {
            base = base.whereLessThan(CREATED_AT, FirestoreValues.timestamp(query.createdTo()));
        }
        if (query.role() != null && query.searchToken() != null) {
            return base.whereArrayContains(ROLE_SEARCH_TOKENS, roleSearchToken(query.role(), query.searchToken()));
        }
        if (query.role() != null) {
            return base.whereArrayContains(ROLES, query.role());
        }
        if (query.searchToken() != null) {
            return base.whereArrayContains(SEARCH_TOKENS, query.searchToken());
        }
        return base;
    }

    private CollectionReference collection() {
        return firestore.collection(COLLECTION);
    }

    private DocumentReference document(String id) {
        return collection().document(id);
    }

    static Map<String, Object> toDocument(User user) {
        List<String> searchTokens = SearchTokens.tokenize(user.email(), user.firstName(), user.lastName());
        Map<String, Object> document = new HashMap<>();
        document.put(ID, user.id());
        document.put(EMAIL, user.email());
        document.put(FIRST_NAME, user.firstName());
        document.put(LAST_NAME, user.lastName());
        document.put(PHONE, user.phone());
        document.put(STATUS, user.status().name());
        document.put(ROLES, user.roles());
        document.put(LAST_LOGIN_AT, FirestoreValues.timestamp(user.lastLoginAt()));
        document.put(CLAIMS_STALE, user.claimsStale());
        document.put(ADDRESS_COUNT, user.addressCount());
        document.put(SEARCH_TOKENS, searchTokens);
        document.put(ROLE_SEARCH_TOKENS, user.roles().stream()
                .flatMap(role -> searchTokens.stream().map(token -> roleSearchToken(role, token)))
                .toList());
        document.put(CREATED_AT, FirestoreValues.timestamp(user.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(user.updatedAt()));
        return document;
    }

    static User fromSnapshot(DocumentSnapshot snapshot) {
        return new User(snapshot.getId(),
                snapshot.getString(EMAIL),
                snapshot.getString(FIRST_NAME),
                snapshot.getString(LAST_NAME),
                snapshot.getString(PHONE),
                FirestoreValues.enumValue(snapshot, STATUS, UserStatus.class),
                FirestoreValues.strings(snapshot, ROLES),
                FirestoreValues.instant(snapshot, LAST_LOGIN_AT),
                FirestoreValues.bool(snapshot, CLAIMS_STALE),
                FirestoreValues.integer(snapshot, ADDRESS_COUNT),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }
}
