package com.shopmcp.inventory.exception;

public class ReservationNotActiveException extends InventoryException {

    public ReservationNotActiveException(String detail) {
        super(InventoryErrorCode.RESERVATION_NOT_ACTIVE, detail);
    }
}
