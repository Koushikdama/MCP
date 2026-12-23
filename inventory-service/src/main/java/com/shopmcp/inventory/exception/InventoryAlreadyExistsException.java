package com.shopmcp.inventory.exception;

public class InventoryAlreadyExistsException extends InventoryException {

    public InventoryAlreadyExistsException(String productId) {
        super(InventoryErrorCode.INVENTORY_ALREADY_EXISTS,
                "An inventory record already exists for product " + productId + ".");
    }
}
