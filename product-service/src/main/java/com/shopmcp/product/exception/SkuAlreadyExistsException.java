package com.shopmcp.product.exception;

public class SkuAlreadyExistsException extends ProductServiceException {

    public SkuAlreadyExistsException(String sku) {
        super(ProductErrorCode.SKU_ALREADY_EXISTS, "SKU '" + sku + "' is already used by this vendor.");
    }
}
