package com.shopmcp.product.exception;

public class CategoryNotFoundException extends ProductServiceException {

    public CategoryNotFoundException(String categoryId) {
        super(ProductErrorCode.CATEGORY_NOT_FOUND, "Category '" + categoryId + "' was not found.");
    }
}
