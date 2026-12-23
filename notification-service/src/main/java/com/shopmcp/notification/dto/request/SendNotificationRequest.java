package com.shopmcp.notification.dto.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.shopmcp.notification.entity.NotificationChannel;
import com.shopmcp.notification.entity.NotificationType;
import com.shopmcp.notification.entity.RecipientType;
import com.shopmcp.notification.validation.ValidationPatterns;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record SendNotificationRequest(
        @NotNull
        @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
        RecipientType recipientType,
        @Pattern(regexp = ValidationPatterns.UUID, message = ValidationPatterns.UUID_MESSAGE)
        String recipientId,
        @NotNull
        @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
        NotificationType type,
        @Size(max = MAX_TITLE_LENGTH)
        String title,
        @Size(max = MAX_MESSAGE_LENGTH)
        String message,
        @Size(max = MAX_CHANNELS)
        @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
        List<@NotNull NotificationChannel> channels,
        @Size(max = MAX_REFERENCE_TYPE_LENGTH)
        @Pattern(regexp = ValidationPatterns.REFERENCE_TYPE)
        String referenceType,
        @Size(max = MAX_REFERENCE_ID_LENGTH)
        String referenceId) {

    public static final int MAX_TITLE_LENGTH = 150;
    public static final int MAX_MESSAGE_LENGTH = 1000;
    public static final int MAX_CHANNELS = 2;
    public static final int MAX_REFERENCE_TYPE_LENGTH = 30;
    public static final int MAX_REFERENCE_ID_LENGTH = 36;
    private static final List<NotificationChannel> DEFAULT_CHANNELS = List.of(NotificationChannel.IN_APP);

    public SendNotificationRequest {
        title = blankToNull(title);
        message = blankToNull(message);
        channels = channels == null || channels.isEmpty()
                ? DEFAULT_CHANNELS
                : channels.stream().distinct().toList();
    }

    @JsonIgnore
    @AssertTrue(message = "recipientId is required for USER and VENDOR and must be null for ADMINS")
    public boolean isRecipientIdValid() {
        return recipientType == null || (recipientType == RecipientType.ADMINS) == (recipientId == null);
    }

    public boolean wants(NotificationChannel channel) {
        return channels.contains(channel);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
