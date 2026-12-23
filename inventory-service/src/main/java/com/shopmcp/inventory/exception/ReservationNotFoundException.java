package com.shopmcp.inventory.exception;

public class ReservationNotFoundException extends InventoryException {

    public ReservationNotFoundException(String reference) {
        super(InventoryErrorCode.RESERVATION_NOT_FOUND, "No reservation exists for " + reference + ".");
    }
}
