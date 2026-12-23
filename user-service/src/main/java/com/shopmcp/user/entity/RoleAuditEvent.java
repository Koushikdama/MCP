package com.shopmcp.user.entity;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record RoleAuditEvent(String id, String actorId, RoleAuditAction action, String roleName, String targetUserId,
                             Map<String, Object> details, Instant createdAt) {

    public RoleAuditEvent {
        details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }
}
