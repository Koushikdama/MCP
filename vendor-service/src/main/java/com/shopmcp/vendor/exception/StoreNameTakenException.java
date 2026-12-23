package com.shopmcp.vendor.exception;

public class StoreNameTakenException extends VendorException {

    private static final String DETAIL = "The store name '%s' is already used by another vendor.";

    public StoreNameTakenException(String storeName) {
        super(VendorErrorCode.STORE_NAME_TAKEN, DETAIL.formatted(storeName));
    }
}
