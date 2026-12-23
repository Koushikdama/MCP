package com.shopmcp.user.service;

import com.shopmcp.user.entity.RoleAuditAction;
import com.shopmcp.user.entity.RoleAuditEvent;
import com.shopmcp.user.entity.RoleChangeSource;
import com.shopmcp.user.util.Ids;
import java.time.Instant;
import java.util.Map;

final class RoleAuditEvents {

    static final String SOURCE = "source";

    private RoleAuditEvents() {
    }

    static RoleAuditEvent assignment(String actorId, RoleAuditAction action, String roleName, String targetUserId,
                                     RoleChangeSource source, Instant now) {
        return new RoleAuditEvent(Ids.newId(), actorId, action, roleName, targetUserId,
                Map.of(SOURCE, source.name()), now);
    }

    static RoleAuditEvent definition(String actorId, RoleAuditAction action, String roleName,
                                     Map<String, Object> details, Instant now) {
        return new RoleAuditEvent(Ids.newId(), actorId, action, roleName, null, details, now);
    }
}
