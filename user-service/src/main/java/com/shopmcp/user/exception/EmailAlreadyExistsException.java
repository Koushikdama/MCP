package com.shopmcp.user.exception;

public class EmailAlreadyExistsException extends UserServiceException {

    public EmailAlreadyExistsException() {
        super(UserErrorCode.EMAIL_ALREADY_EXISTS, "An account with this email already exists.");
    }
}
