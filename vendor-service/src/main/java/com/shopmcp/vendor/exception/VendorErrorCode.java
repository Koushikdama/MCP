package com.shopmcp.vendor.exception;

import org.springframework.http.HttpStatus;

public enum VendorErrorCode {

    VENDOR_NOT_FOUND(HttpStatus.NOT_FOUND, "Vendor not found"),
    VENDOR_APPLICATION_EXISTS(HttpStatus.CONFLICT, "Vendor application exists"),
    STORE_NAME_TAKEN(HttpStatus.CONFLICT, "Store name taken"),
    INVALID_VENDOR_STATE(HttpStatus.CONFLICT, "Invalid vendor state"),
    CANNOT_APPROVE_OWN_STORE(HttpStatus.CONFLICT, "Cannot approve own store"),
    VENDOR_NOT_ACTIVE(HttpStatus.FORBIDDEN, "Vendor not active"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found");

    private final HttpStatus status;
    private final String title;

    VendorErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
