package com.shopmcp.product.exception;

public class ProductDeactivatedByAdminException extends ProductServiceException {

    public ProductDeactivatedByAdminException() {
        super(ProductErrorCode.PRODUCT_DEACTIVATED_BY_ADMIN,
                "An admin deactivated this product. Only an admin can activate it again.");
    }
}
