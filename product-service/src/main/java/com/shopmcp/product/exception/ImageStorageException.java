package com.shopmcp.product.exception;

public class ImageStorageException extends ProductServiceException {

    private static final String DETAIL = "Image storage failed.";

    public ImageStorageException() {
        super(ProductErrorCode.IMAGE_STORAGE_FAILED, DETAIL);
    }

    public ImageStorageException(Throwable cause) {
        super(ProductErrorCode.IMAGE_STORAGE_FAILED, DETAIL, cause);
    }
}
