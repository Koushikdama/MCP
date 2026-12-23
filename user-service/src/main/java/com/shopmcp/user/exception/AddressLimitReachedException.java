package com.shopmcp.user.exception;

public class AddressLimitReachedException extends UserServiceException {

    public AddressLimitReachedException(int limit) {
        super(UserErrorCode.ADDRESS_LIMIT_REACHED, "A user can have at most " + limit + " addresses.");
    }
}
