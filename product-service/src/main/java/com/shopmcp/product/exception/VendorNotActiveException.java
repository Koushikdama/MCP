package com.shopmcp.product.exception;

public class VendorNotActiveException extends ProductServiceException {

    public VendorNotActiveException() {
        super(ProductErrorCode.VENDOR_NOT_ACTIVE, "Your vendor account is not approved.");
    }
}
