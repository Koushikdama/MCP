package com.shopmcp.product.exception;

public class ImageLimitReachedException extends ProductServiceException {

    public ImageLimitReachedException(int maxImages) {
        super(ProductErrorCode.IMAGE_LIMIT_REACHED, "A product can have at most " + maxImages + " images.");
    }
}
