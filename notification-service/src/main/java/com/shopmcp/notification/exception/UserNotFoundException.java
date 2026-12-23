package com.shopmcp.notification.exception;

import org.springframework.http.HttpStatus;

public class UserNotFoundException extends ShopException {

    public static final String CODE = "USER_NOT_FOUND";
    private static final String TITLE = "User not found";

    public UserNotFoundException(String userId) {
        super(CODE, HttpStatus.NOT_FOUND, TITLE, "User " + userId + " was not found.");
    }
}
