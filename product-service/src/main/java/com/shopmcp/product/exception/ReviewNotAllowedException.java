package com.shopmcp.product.exception;

public class ReviewNotAllowedException extends ProductServiceException {

    private ReviewNotAllowedException(String detail) {
        super(ProductErrorCode.REVIEW_NOT_ALLOWED, detail);
    }

    public static ReviewNotAllowedException notDelivered() {
        return new ReviewNotAllowedException("Only customers who received this product can review it.");
    }

    public static ReviewNotAllowedException ownProduct() {
        return new ReviewNotAllowedException("You cannot review a product of your own store.");
    }
}
