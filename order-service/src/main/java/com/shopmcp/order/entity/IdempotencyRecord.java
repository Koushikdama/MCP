package com.shopmcp.order.entity;

import java.time.Instant;

public record IdempotencyRecord(String id, String userId, IdempotencyScope scope, String idempotencyKey,
                                String requestHash, IdempotencyStatus status, Integer responseStatus,
                                String responseBody, String resourceId, Instant createdAt, Instant updatedAt,
                                Instant expiresAt) {

    public static IdempotencyRecord claim(String id, String userId, IdempotencyScope scope, String idempotencyKey,
                                          String requestHash, Instant now, Instant expiresAt) {
        return new IdempotencyRecord(id, userId, scope, idempotencyKey, requestHash, IdempotencyStatus.IN_PROGRESS,
                null, null, null, now, now, expiresAt);
    }

    public boolean isCompleted() {
        return status == IdempotencyStatus.COMPLETED;
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    public boolean isStaleClaim(Instant staleBefore) {
        return !isCompleted() && createdAt != null && createdAt.isBefore(staleBefore);
    }
}
