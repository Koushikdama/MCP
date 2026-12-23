package com.shopmcp.product.exception;

public class ProductNotFoundException extends ProductServiceException {

    public ProductNotFoundException(String productId) {
        super(ProductErrorCode.PRODUCT_NOT_FOUND, "Product '" + productId + "' was not found.");
    }
}
