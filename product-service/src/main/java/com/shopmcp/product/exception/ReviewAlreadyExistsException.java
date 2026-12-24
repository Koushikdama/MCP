package com.shopmcp.product.exception;

public class ReviewAlreadyExistsException extends ProductServiceException {

    public ReviewAlreadyExistsException() {
        super(ProductErrorCode.REVIEW_ALREADY_EXISTS, "You already reviewed this product. Edit your review instead.");
    }
}
