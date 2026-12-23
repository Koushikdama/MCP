package com.shopmcp.user.repository;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.entity.RoleAuditEvent;
import com.shopmcp.user.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Repository;

@Repository
public class RoleAuditRepository {

    static final String COLLECTION = "role_audit_events";
    static final String ID = "id";
    static final String ACTOR_ID = "actorId";
    static final String ACTION = "action";
    static final String ROLE_NAME = "roleName";
    static final String TARGET_USER_ID = "targetUserId";
    static final String DETAILS = "details";
    static final String CREATED_AT = "createdAt";

    private final Firestore firestore;

    public RoleAuditRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public void append(Tx tx, RoleAuditEvent event) {
        tx.transaction().create(firestore.collection(COLLECTION).document(event.id()), toDocument(event));
    }

    static Map<String, Object> toDocument(RoleAuditEvent event) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, event.id());
        document.put(ACTOR_ID, event.actorId());
        document.put(ACTION, event.action().name());
        document.put(ROLE_NAME, event.roleName());
        document.put(TARGET_USER_ID, event.targetUserId());
        document.put(DETAILS, event.details());
        document.put(CREATED_AT, FirestoreValues.timestamp(event.createdAt()));
        return document;
    }
}
