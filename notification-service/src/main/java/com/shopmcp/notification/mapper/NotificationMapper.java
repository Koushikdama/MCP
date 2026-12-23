package com.shopmcp.notification.mapper;

import com.shopmcp.notification.dto.response.NotificationResponse;
import com.shopmcp.notification.entity.Notification;

public final class NotificationMapper {

    private NotificationMapper() {
    }

    public static NotificationResponse toResponse(Notification notification) {
        return new NotificationResponse(notification.id(), notification.type(), notification.title(),
                notification.message(), notification.referenceType(), notification.referenceId(),
                notification.read(), notification.readAt(), notification.createdAt());
    }
}
