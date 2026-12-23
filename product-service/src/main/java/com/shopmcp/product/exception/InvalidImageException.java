package com.shopmcp.product.exception;

public class InvalidImageException extends ProductServiceException {

    public InvalidImageException(String detail) {
        super(ProductErrorCode.INVALID_IMAGE, detail);
    }
}
