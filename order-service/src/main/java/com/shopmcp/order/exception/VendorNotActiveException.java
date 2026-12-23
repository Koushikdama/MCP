package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class VendorNotActiveException extends ShopException {

    public static final String CODE = "VENDOR_NOT_ACTIVE";

    public VendorNotActiveException() {
        super(CODE, HttpStatus.FORBIDDEN, "Vendor not active", "Your vendor account is not approved.");
    }
}
