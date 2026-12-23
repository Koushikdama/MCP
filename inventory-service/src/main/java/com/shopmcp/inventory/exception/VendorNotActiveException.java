package com.shopmcp.inventory.exception;

public class VendorNotActiveException extends InventoryException {

    public VendorNotActiveException() {
        super(InventoryErrorCode.VENDOR_NOT_ACTIVE, "Your vendor account is not approved.");
    }
}
