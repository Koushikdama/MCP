package com.shopmcp.vendor.repository;

public enum VendorSortField {

    CREATED_AT(VendorFields.CREATED_AT),
    STORE_NAME(VendorFields.STORE_NAME_KEY);

    private final String fieldPath;

    VendorSortField(String fieldPath) {
        this.fieldPath = fieldPath;
    }

    String fieldPath() {
        return fieldPath;
    }
}
