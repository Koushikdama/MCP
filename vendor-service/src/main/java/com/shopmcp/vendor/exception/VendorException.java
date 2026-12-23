package com.shopmcp.vendor.exception;

import java.util.Map;

public abstract class VendorException extends ShopException {

    protected VendorException(VendorErrorCode errorCode, String detail) {
        this(errorCode, detail, null);
    }

    protected VendorException(VendorErrorCode errorCode, String detail, Throwable cause) {
        super(errorCode.name(), errorCode.status(), errorCode.title(), detail, Map.of(), cause);
    }
}
