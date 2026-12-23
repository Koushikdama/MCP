package com.shopmcp.product.exception;

public class CategoryAlreadyExistsException extends ProductServiceException {

    public CategoryAlreadyExistsException(String slug) {
        super(ProductErrorCode.CATEGORY_ALREADY_EXISTS, "A category with slug '" + slug + "' already exists.");
    }
}
