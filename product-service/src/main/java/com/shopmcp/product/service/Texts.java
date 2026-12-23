package com.shopmcp.product.service;

final class Texts {

    private Texts() {
    }

    static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
