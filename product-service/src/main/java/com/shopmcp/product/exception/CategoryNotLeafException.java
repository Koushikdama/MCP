package com.shopmcp.product.exception;

public class CategoryNotLeafException extends ValidationException {

    private static final String FIELD = "categoryId";
    private static final String MESSAGE = "must be a leaf category";

    public CategoryNotLeafException(String categoryId) {
        super(FIELD, MESSAGE, categoryId);
    }
}
