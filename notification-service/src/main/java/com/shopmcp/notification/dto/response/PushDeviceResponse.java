package com.shopmcp.notification.dto.response;

import com.shopmcp.notification.entity.PushPlatform;
import java.time.Instant;

public record PushDeviceResponse(String id, PushPlatform platform, Instant createdAt, Instant lastSeenAt) {
}
