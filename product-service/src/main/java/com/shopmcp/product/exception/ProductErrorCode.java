package com.shopmcp.product.exception;

import org.springframework.http.HttpStatus;

public enum ProductErrorCode {

    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Product not found"),
    CATEGORY_NOT_FOUND(HttpStatus.NOT_FOUND, "Category not found"),
    CATEGORY_ALREADY_EXISTS(HttpStatus.CONFLICT, "Category already exists"),
    CATEGORY_NOT_EMPTY(HttpStatus.CONFLICT, "Category not empty"),
    CATEGORY_DEPTH_EXCEEDED(HttpStatus.BAD_REQUEST, "Category depth exceeded"),
    SKU_ALREADY_EXISTS(HttpStatus.CONFLICT, "SKU already exists"),
    PRODUCT_DEACTIVATED_BY_ADMIN(HttpStatus.CONFLICT, "Product deactivated by an admin"),
    REVIEW_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Review not allowed"),
    REVIEW_ALREADY_EXISTS(HttpStatus.CONFLICT, "Review already exists"),
    REVIEW_HIDDEN(HttpStatus.CONFLICT, "Review hidden"),
    REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, "Review not found"),
    WISHLIST_FULL(HttpStatus.CONFLICT, "Wishlist full"),
    VENDOR_NOT_ACTIVE(HttpStatus.FORBIDDEN, "Vendor not active"),
    INVALID_IMAGE(HttpStatus.BAD_REQUEST, "Invalid image"),
    IMAGE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "Image too large"),
    IMAGE_LIMIT_REACHED(HttpStatus.CONFLICT, "Image limit reached"),
    IMAGE_NOT_FOUND(HttpStatus.NOT_FOUND, "Image not found"),
    IMAGE_STORAGE_FAILED(HttpStatus.BAD_GATEWAY, "Image storage failed");

    private final HttpStatus status;
    private final String title;

    ProductErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
