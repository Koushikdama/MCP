package com.shopmcp.product.exception;

public class ReviewHiddenException extends ProductServiceException {

    public ReviewHiddenException() {
        super(ProductErrorCode.REVIEW_HIDDEN, "An admin hid this review. It cannot be deleted.");
    }
}
