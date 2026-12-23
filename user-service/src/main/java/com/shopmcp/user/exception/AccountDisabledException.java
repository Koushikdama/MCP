package com.shopmcp.user.exception;

public class AccountDisabledException extends UserServiceException {

    public AccountDisabledException() {
        super(UserErrorCode.ACCOUNT_DISABLED, "This account has been disabled.");
    }
}
