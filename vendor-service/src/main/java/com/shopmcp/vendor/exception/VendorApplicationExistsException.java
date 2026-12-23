package com.shopmcp.vendor.exception;

import com.shopmcp.vendor.entity.VendorStatus;

public class VendorApplicationExistsException extends VendorException {

    private static final String WITH_STATUS = "You already have a vendor application with status %s.";
    private static final String CONCURRENT = "You already have a vendor application.";

    private VendorApplicationExistsException(String detail) {
        super(VendorErrorCode.VENDOR_APPLICATION_EXISTS, detail);
    }

    public static VendorApplicationExistsException withStatus(VendorStatus status) {
        return new VendorApplicationExistsException(WITH_STATUS.formatted(status));
    }

    public static VendorApplicationExistsException concurrent() {
        return new VendorApplicationExistsException(CONCURRENT);
    }
}
