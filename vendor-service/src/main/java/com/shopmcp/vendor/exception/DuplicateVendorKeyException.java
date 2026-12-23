package com.shopmcp.vendor.exception;

public class DuplicateVendorKeyException extends VendorException {

    private static final String DETAIL = "Another vendor already uses this %s.";

    private final UniqueVendorKey key;

    public DuplicateVendorKeyException(UniqueVendorKey key) {
        super(errorCodeFor(key), DETAIL.formatted(key));
        this.key = key;
    }

    public UniqueVendorKey key() {
        return key;
    }

    public boolean isUserKey() {
        return key == UniqueVendorKey.USER;
    }

    private static VendorErrorCode errorCodeFor(UniqueVendorKey key) {
        return key == UniqueVendorKey.USER ? VendorErrorCode.VENDOR_APPLICATION_EXISTS
                : VendorErrorCode.STORE_NAME_TAKEN;
    }
}
