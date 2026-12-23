package com.shopmcp.product.exception;

import java.util.Map;

public abstract class ProductServiceException extends ShopException {

    protected ProductServiceException(ProductErrorCode errorCode, String detail) {
        super(errorCode.name(), errorCode.status(), errorCode.title(), detail);
    }

    protected ProductServiceException(ProductErrorCode errorCode, String detail, Throwable cause) {
        super(errorCode.name(), errorCode.status(), errorCode.title(), detail, Map.of(), cause);
    }
}
