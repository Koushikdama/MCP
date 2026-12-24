package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class SupportQueryClosedException extends ShopException {

    public static final String CODE = "SUPPORT_QUERY_CLOSED";

    public SupportQueryClosedException() {
        super(CODE, HttpStatus.CONFLICT, "Query closed", "This query is closed. Open a new one.");
    }
}
