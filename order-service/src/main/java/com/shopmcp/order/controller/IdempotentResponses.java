package com.shopmcp.order.controller;

import com.shopmcp.order.service.IdempotentResult;
import java.net.URI;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

final class IdempotentResponses {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotency-Replayed";
    private static final String ORDERS_PATH = "/api/orders/";

    private IdempotentResponses() {
    }

    static ResponseEntity<Object> toResponseEntity(IdempotentResult result) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(result.status())
                .contentType(result.isProblem() ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON);
        if (result.replayed()) {
            builder.header(REPLAYED_HEADER, Boolean.TRUE.toString());
        }
        if (result.status() == IdempotentResult.CREATED && result.resourceId() != null) {
            builder.location(URI.create(ORDERS_PATH + result.resourceId()));
        }
        return builder.body(result.body());
    }
}
