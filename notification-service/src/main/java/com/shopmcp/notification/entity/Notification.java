package com.shopmcp.notification.entity;

import com.shopmcp.notification.util.Ids;
import java.time.Instant;

public record Notification(String id,
                           String userId,
                           NotificationType type,
                           String title,
                           String message,
                           String referenceType,
                           String referenceId,
                           boolean read,
                           Instant readAt,
                           Instant createdAt) {

    public static Notification create(String userId, NotificationType type, String title, String message,
                                      String referenceType, String referenceId, Instant createdAt) {
        return new Notification(Ids.newId(), userId, type, title, message, referenceType, referenceId, false, null,
                createdAt);
    }

    public Notification markRead(Instant at) {
        if (read) {
            return this;
        }
        return new Notification(id, userId, type, title, message, referenceType, referenceId, true, at, createdAt);
    }

    public boolean belongsTo(String candidateUserId) {
        return userId.equals(candidateUserId);
    }
}
