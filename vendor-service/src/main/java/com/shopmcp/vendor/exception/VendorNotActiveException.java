package com.shopmcp.vendor.exception;

import com.shopmcp.vendor.entity.VendorStatus;

public class VendorNotActiveException extends VendorException {

    private static final String DETAIL = "Your store has status %s. Only approved vendors can do this.";

    public VendorNotActiveException(VendorStatus status) {
        super(VendorErrorCode.VENDOR_NOT_ACTIVE, DETAIL.formatted(status));
    }
}
