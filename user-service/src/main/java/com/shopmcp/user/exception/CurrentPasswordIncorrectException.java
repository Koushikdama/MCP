package com.shopmcp.user.exception;

public class CurrentPasswordIncorrectException extends UserServiceException {

    public CurrentPasswordIncorrectException() {
        super(UserErrorCode.CURRENT_PASSWORD_INCORRECT, "The current password is incorrect.");
    }
}
