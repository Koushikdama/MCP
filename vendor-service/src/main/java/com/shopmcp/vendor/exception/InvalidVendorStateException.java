package com.shopmcp.vendor.exception;

import com.shopmcp.vendor.entity.VendorStatus;

public class InvalidVendorStateException extends VendorException {

    private static final String TRANSITION = "A vendor with status %s cannot be changed to %s.";
    private static final String CONCURRENT = "The vendor was modified concurrently, reload and retry.";

    private InvalidVendorStateException(String detail, Throwable cause) {
        super(VendorErrorCode.INVALID_VENDOR_STATE, detail, cause);
    }

    public static InvalidVendorStateException transition(VendorStatus from, VendorStatus to) {
        return new InvalidVendorStateException(TRANSITION.formatted(from, to), null);
    }

    public static InvalidVendorStateException concurrentModification(Throwable cause) {
        return new InvalidVendorStateException(CONCURRENT, cause);
    }
}
