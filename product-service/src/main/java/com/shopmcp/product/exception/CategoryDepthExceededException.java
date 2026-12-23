package com.shopmcp.product.exception;

public class CategoryDepthExceededException extends ProductServiceException {

    public CategoryDepthExceededException(String detail) {
        super(ProductErrorCode.CATEGORY_DEPTH_EXCEEDED, detail);
    }
}
