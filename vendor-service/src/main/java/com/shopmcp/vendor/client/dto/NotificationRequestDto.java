package com.shopmcp.vendor.client.dto;

import java.util.List;

public record NotificationRequestDto(RecipientType recipientType, String recipientId, NotificationType type,
                                     String title, String message, List<NotificationChannel> channels,
                                     String referenceType, String referenceId) {

    public NotificationRequestDto {
        channels = List.copyOf(channels);
    }
}
