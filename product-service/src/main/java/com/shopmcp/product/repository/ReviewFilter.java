package com.shopmcp.product.repository;

import com.shopmcp.product.entity.ReviewStatus;

public record ReviewFilter(String productId, String vendorId, ReviewStatus status, Integer rating) {

    public static ReviewFilter visibleOf(String productId, Integer rating) {
        return new ReviewFilter(productId, null, ReviewStatus.VISIBLE, rating);
    }

    public ReviewFilter ofVendor(String storeId) {
        return new ReviewFilter(productId, storeId, status, rating);
    }
}
