package com.shopmcp.inventory.exception;

import org.springframework.http.HttpStatus;

public enum InventoryErrorCode {

    INVENTORY_NOT_FOUND(HttpStatus.NOT_FOUND, "Inventory not found"),
    INVENTORY_ALREADY_EXISTS(HttpStatus.CONFLICT, "Inventory already exists"),
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT, "Insufficient stock"),
    INVALID_STOCK_ADJUSTMENT(HttpStatus.BAD_REQUEST, "Invalid stock adjustment"),
    RESERVATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Reservation not found"),
    RESERVATION_NOT_ACTIVE(HttpStatus.CONFLICT, "Reservation not active"),
    VENDOR_NOT_ACTIVE(HttpStatus.FORBIDDEN, "Vendor not active");

    private final HttpStatus status;
    private final String title;

    InventoryErrorCode(HttpStatus status, String title) {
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
