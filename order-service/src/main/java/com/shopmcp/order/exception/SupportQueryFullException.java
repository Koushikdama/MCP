package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class SupportQueryFullException extends ShopException {

    public static final String CODE = "SUPPORT_QUERY_FULL";

    public SupportQueryFullException(int limit) {
        super(CODE, HttpStatus.CONFLICT, "Query full", "A query can hold " + limit + " messages. Open a new one.");
    }
}
