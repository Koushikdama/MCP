package com.shopmcp.notification.service;

import com.shopmcp.notification.client.dto.UserSummaryDto;

public record Recipient(String userId, String email, String firstName, String status) {

    static final String DISABLED_STATUS = "DISABLED";

    public static Recipient ofUserId(String userId) {
        return new Recipient(userId, null, null, null);
    }

    public static Recipient from(UserSummaryDto user) {
        return new Recipient(user.id(), user.email(), user.firstName(), user.status());
    }

    public boolean hasEmail() {
        return email != null && !email.isBlank();
    }

    public boolean isDisabled() {
        return DISABLED_STATUS.equals(status);
    }
}
