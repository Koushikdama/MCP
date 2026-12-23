package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class ReservationNotActiveException extends ShopException {

    public static final String CODE = "RESERVATION_NOT_ACTIVE";

    public ReservationNotActiveException(String reservationId) {
        super(CODE, HttpStatus.CONFLICT, "Reservation not active",
                "Reservation " + reservationId + " is no longer active.");
    }
}
