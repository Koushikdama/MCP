package com.shopmcp.product.exception;

public class ImageNotFoundException extends ProductServiceException {

    public ImageNotFoundException(String imageId) {
        super(ProductErrorCode.IMAGE_NOT_FOUND, "Image '" + imageId + "' was not found.");
    }
}
