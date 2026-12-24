package com.shopmcp.product.exception;

public class WishlistFullException extends ProductServiceException {

    public WishlistFullException(int maxItems) {
        super(ProductErrorCode.WISHLIST_FULL, "A wishlist holds at most " + maxItems + " products.");
    }
}
