package com.shopmcp.vendor.exception;

public class VendorNotFoundException extends VendorException {

    private static final String UNKNOWN_VENDOR = "The vendor was not found.";
    private static final String NO_APPLICATION = "You have not applied to become a vendor.";
    private static final String NO_VENDOR_FOR_USER = "The user has no vendor profile.";

    private VendorNotFoundException(String detail) {
        super(VendorErrorCode.VENDOR_NOT_FOUND, detail);
    }

    public static VendorNotFoundException byId() {
        return new VendorNotFoundException(UNKNOWN_VENDOR);
    }

    public static VendorNotFoundException forCurrentUser() {
        return new VendorNotFoundException(NO_APPLICATION);
    }

    public static VendorNotFoundException forUser() {
        return new VendorNotFoundException(NO_VENDOR_FOR_USER);
    }
}
