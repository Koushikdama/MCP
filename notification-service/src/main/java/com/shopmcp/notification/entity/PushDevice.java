package com.shopmcp.notification.entity;

import com.shopmcp.notification.util.Hashes;
import java.time.Instant;

public record PushDevice(String id,
                         String userId,
                         String token,
                         PushPlatform platform,
                         Instant createdAt,
                         Instant lastSeenAt) {

    public static PushDevice create(String userId, String token, PushPlatform platform, Instant now) {
        return new PushDevice(idFor(token), userId, token, platform, now, now);
    }

    public static String idFor(String token) {
        return Hashes.sha256Hex(token);
    }

    public PushDevice seen(PushPlatform currentPlatform, Instant now) {
        return new PushDevice(id, userId, token, currentPlatform, createdAt, now);
    }

    public boolean belongsTo(String candidateUserId) {
        return userId.equals(candidateUserId);
    }
}
