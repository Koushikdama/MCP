package com.shopmcp.notification.exception;

import org.springframework.http.HttpStatus;

public class NotificationNotFoundException extends ShopException {

    public static final String CODE = "NOTIFICATION_NOT_FOUND";
    private static final String TITLE = "Notification not found";

    public NotificationNotFoundException(String notificationId) {
        super(CODE, HttpStatus.NOT_FOUND, TITLE, "Notification " + notificationId + " was not found.");
    }
}
