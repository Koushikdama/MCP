package com.shopmcp.product.exception;

public class ImageTooLargeException extends ProductServiceException {

    public ImageTooLargeException(long maxSizeBytes) {
        super(ProductErrorCode.IMAGE_TOO_LARGE, "The image must not exceed " + maxSizeBytes + " bytes.");
    }
}
