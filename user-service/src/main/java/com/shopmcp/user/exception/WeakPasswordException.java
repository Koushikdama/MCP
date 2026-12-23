package com.shopmcp.user.exception;

public class WeakPasswordException extends UserServiceException {

    public WeakPasswordException(String detail) {
        super(UserErrorCode.WEAK_PASSWORD, detail);
    }
}
