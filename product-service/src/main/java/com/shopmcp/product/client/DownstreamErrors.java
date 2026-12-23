package com.shopmcp.product.client;

import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;

final class DownstreamErrors {

    private DownstreamErrors() {
    }

    static boolean isStatus(Throwable error, HttpStatus status) {
        return error instanceof WebClientResponseException response
                && response.getStatusCode().value() == status.value();
    }

    static boolean isUnexpectedResponse(Throwable error) {
        return error instanceof WebClientResponseException && !RetryPolicy.isTransient(error);
    }
}
