package com.shopmcp.inventory.exception;

public class InventoryNotFoundException extends InventoryException {

    public InventoryNotFoundException(String productId) {
        super(InventoryErrorCode.INVENTORY_NOT_FOUND, "No inventory record exists for product " + productId + ".");
    }
}
