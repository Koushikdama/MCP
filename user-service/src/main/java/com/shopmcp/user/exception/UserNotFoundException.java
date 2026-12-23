package com.shopmcp.user.exception;

public class UserNotFoundException extends UserServiceException {

    public UserNotFoundException(String userId) {
        super(UserErrorCode.USER_NOT_FOUND, "User " + userId + " was not found.");
    }
}
