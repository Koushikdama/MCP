package com.shopmcp.user.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.entity.RoleType;
import com.shopmcp.user.repository.support.FirestoreReactive;
import com.shopmcp.user.repository.support.FirestoreValues;
import com.shopmcp.user.util.SearchTokens;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class RoleRepository {

    static final String COLLECTION = "roles";
    static final String UNIQUE_NAMES = "uniq_role_names";
    static final String COUNTERS = "role_counters";
    static final String CUSTOM_COUNTER = "custom";
    static final String COUNT = "count";
    static final String ROLE_ID = "roleId";
    static final String ID = "id";
    static final String NAME = "name";
    static final String DESCRIPTION = "description";
    static final String SYSTEM = "system";
    static final String PERMISSIONS = "permissions";
    static final String CREATED_BY = "createdBy";
    static final String SEARCH_TOKENS = "searchTokens";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public RoleRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Role> findById(String id) {
        if (!DocumentIds.isValid(id)) {
            return Mono.empty();
        }
        return FirestoreReactive.existing(() -> document(id).get()).map(RoleRepository::fromSnapshot);
    }

    public Mono<Role> findById(Tx tx, String id) {
        if (!DocumentIds.isValid(id)) {
            return Mono.empty();
        }
        return FirestoreReactive.existing(() -> tx.transaction().get(document(id))).map(RoleRepository::fromSnapshot);
    }

    public Mono<Role> findByName(Tx tx, String name) {
        if (!DocumentIds.isValid(name)) {
            return Mono.empty();
        }
        return FirestoreReactive.existing(() -> tx.transaction().get(uniqueName(name)))
                .map(snapshot -> snapshot.getString(ROLE_ID))
                .flatMap(roleId -> findById(tx, roleId));
    }

    public Mono<Boolean> existsByName(Tx tx, String name) {
        return FirestoreReactive.existing(() -> tx.transaction().get(uniqueName(name))).hasElement();
    }

    public Mono<Long> customRoleCount(Tx tx) {
        return FirestoreReactive.mono(() -> tx.transaction().get(customCounter()))
                .map(snapshot -> FirestoreValues.longValue(snapshot, COUNT));
    }

    public void setCustomRoleCount(Tx tx, long count) {
        tx.transaction().set(customCounter(), Map.of(COUNT, count));
    }

    public void create(Tx tx, Role role) {
        tx.transaction().create(document(role.id()), toDocument(role));
        tx.transaction().create(uniqueName(role.name()), Map.of(ROLE_ID, role.id(), NAME, role.name()));
    }

    public void save(Tx tx, Role role) {
        tx.transaction().set(document(role.id()), toDocument(role));
    }

    public void delete(Tx tx, Role role) {
        tx.transaction().delete(document(role.id()));
        tx.transaction().delete(uniqueName(role.name()));
    }

    public Flux<Role> findAll() {
        return FirestoreReactive.documents(collection()).map(RoleRepository::fromSnapshot);
    }

    public Flux<Role> search(RoleQuery query) {
        Query ordered = filtered(query)
                .orderBy(query.sortField(), query.descending() ? Query.Direction.DESCENDING : Query.Direction.ASCENDING)
                .offset(query.offset())
                .limit(query.limit());
        return FirestoreReactive.documents(ordered).map(RoleRepository::fromSnapshot);
    }

    public Mono<Long> count(RoleQuery query) {
        return FirestoreReactive.count(filtered(query));
    }

    private Query filtered(RoleQuery query) {
        Query base = collection();
        if (query.type() != null) {
            base = base.whereEqualTo(SYSTEM, query.type() == RoleType.SYSTEM);
        }
        if (query.searchToken() != null) {
            base = base.whereArrayContains(SEARCH_TOKENS, query.searchToken());
        }
        return base;
    }

    private CollectionReference collection() {
        return firestore.collection(COLLECTION);
    }

    private DocumentReference document(String id) {
        return collection().document(id);
    }

    private DocumentReference uniqueName(String name) {
        return firestore.collection(UNIQUE_NAMES).document(name);
    }

    private DocumentReference customCounter() {
        return firestore.collection(COUNTERS).document(CUSTOM_COUNTER);
    }

    static Map<String, Object> toDocument(Role role) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, role.id());
        document.put(NAME, role.name());
        document.put(DESCRIPTION, role.description());
        document.put(SYSTEM, role.system());
        document.put(PERMISSIONS, role.permissions());
        document.put(CREATED_BY, role.createdBy());
        document.put(SEARCH_TOKENS, SearchTokens.tokenize(role.name(), role.description()));
        document.put(CREATED_AT, FirestoreValues.timestamp(role.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(role.updatedAt()));
        return document;
    }

    static Role fromSnapshot(DocumentSnapshot snapshot) {
        return new Role(snapshot.getId(),
                snapshot.getString(NAME),
                snapshot.getString(DESCRIPTION),
                FirestoreValues.bool(snapshot, SYSTEM),
                FirestoreValues.strings(snapshot, PERMISSIONS),
                snapshot.getString(CREATED_BY),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }
}
