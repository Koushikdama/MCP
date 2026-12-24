package com.shopmcp.product.exception;

public class ReviewNotFoundException extends ProductServiceException {

    public ReviewNotFoundException() {
        super(ProductErrorCode.REVIEW_NOT_FOUND, "The review was not found.");
    }
}
