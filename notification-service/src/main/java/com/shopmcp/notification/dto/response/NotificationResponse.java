package com.shopmcp.notification.dto.response;

import com.shopmcp.notification.entity.NotificationType;
import java.time.Instant;

public record NotificationResponse(String id,
                                   NotificationType type,
                                   String title,
                                   String message,
                                   String referenceType,
                                   String referenceId,
                                   boolean read,
                                   Instant readAt,
                                   Instant createdAt) {
}
