package com.shopmcp.cart.service;

import com.shopmcp.cart.exception.DownstreamTimeoutException;
import com.shopmcp.cart.exception.DownstreamUnavailableException;

final class DownstreamFailures {

    private DownstreamFailures() {
    }

    static boolean isDownstreamFailure(Throwable error) {
        return error instanceof DownstreamUnavailableException || error instanceof DownstreamTimeoutException;
    }
}
