package com.shopmcp.vendor.exception;

public class VendorVersionConflictException extends VendorException {

    private static final String DETAIL = "The vendor was modified concurrently.";

    public VendorVersionConflictException() {
        this(null);
    }

    public VendorVersionConflictException(Throwable cause) {
        super(VendorErrorCode.INVALID_VENDOR_STATE, DETAIL, cause);
    }
}
