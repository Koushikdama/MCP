package com.shopmcp.product.service;

public enum CatalogView {

    PUBLIC,
    FULL;

    public static CatalogView of(boolean fullAccess) {
        return fullAccess ? FULL : PUBLIC;
    }

    public boolean isFull() {
        return this == FULL;
    }
}
