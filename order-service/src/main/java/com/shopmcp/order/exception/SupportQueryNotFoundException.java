package com.shopmcp.order.exception;

import org.springframework.http.HttpStatus;

public class SupportQueryNotFoundException extends ShopException {

    public static final String CODE = "SUPPORT_QUERY_NOT_FOUND";

    public SupportQueryNotFoundException(String queryId) {
        super(CODE, HttpStatus.NOT_FOUND, "Query not found", "Query " + queryId + " was not found.");
    }
}
