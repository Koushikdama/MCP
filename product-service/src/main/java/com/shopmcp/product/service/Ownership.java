package com.shopmcp.product.service;

import com.shopmcp.product.entity.Product;
import com.shopmcp.product.exception.ProductNotFoundException;

final class Ownership {

    private Ownership() {
    }

    static Product requireOwned(Product product, String vendorId) {
        if (!product.isOwnedBy(vendorId)) {
            throw new ProductNotFoundException(product.id());
        }
        return product;
    }
}
