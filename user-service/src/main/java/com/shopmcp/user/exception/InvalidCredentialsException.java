package com.shopmcp.user.exception;

public class InvalidCredentialsException extends UserServiceException {

    public InvalidCredentialsException() {
        super(UserErrorCode.INVALID_CREDENTIALS, "Email or password is incorrect.");
    }
}
