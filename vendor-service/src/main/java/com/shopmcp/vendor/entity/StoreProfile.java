package com.shopmcp.vendor.entity;

import com.shopmcp.vendor.util.SearchTokens;

public record StoreProfile(String storeName, String slug, String description, String businessEmail,
                           String businessPhone, PickupAddress pickupAddress) {

    public String storeNameKey() {
        return SearchTokens.normalize(storeName);
    }
}
