package com.shopmcp.user.exception;

public class AddressNotFoundException extends UserServiceException {

    public AddressNotFoundException(String addressId) {
        super(UserErrorCode.ADDRESS_NOT_FOUND, "Address " + addressId + " was not found.");
    }
}
