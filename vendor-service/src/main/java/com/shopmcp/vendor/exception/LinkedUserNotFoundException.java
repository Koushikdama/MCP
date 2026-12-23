package com.shopmcp.vendor.exception;

public class LinkedUserNotFoundException extends VendorException {

    private static final String DETAIL = "The user linked to this vendor does not exist.";

    public LinkedUserNotFoundException(Throwable cause) {
        super(VendorErrorCode.USER_NOT_FOUND, DETAIL, cause);
    }
}
