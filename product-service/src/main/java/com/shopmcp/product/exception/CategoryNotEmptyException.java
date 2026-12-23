package com.shopmcp.product.exception;

public class CategoryNotEmptyException extends ProductServiceException {

    public CategoryNotEmptyException(String detail) {
        super(ProductErrorCode.CATEGORY_NOT_EMPTY, detail);
    }
}
