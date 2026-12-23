package com.shopmcp.vendor.client;

import org.springframework.web.reactive.function.client.WebClientResponseException;

final class DownstreamErrors {

    private DownstreamErrors() {
    }

    static boolean isServerError(Throwable error) {
        return error instanceof WebClientResponseException response && response.getStatusCode().is5xxServerError();
    }
}
