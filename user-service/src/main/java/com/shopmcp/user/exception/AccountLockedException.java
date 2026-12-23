package com.shopmcp.user.exception;

public class AccountLockedException extends UserServiceException {

    public AccountLockedException() {
        super(UserErrorCode.ACCOUNT_LOCKED, "Too many failed sign-in attempts. Try again later.");
    }
}
