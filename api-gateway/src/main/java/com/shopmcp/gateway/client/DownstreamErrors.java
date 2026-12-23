package com.shopmcp.gateway.client;

import com.shopmcp.gateway.exception.DownstreamUnavailableException;
import com.shopmcp.gateway.exception.ErrorCode;
import com.shopmcp.gateway.exception.ShopException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

final class DownstreamErrors {

    private DownstreamErrors() {
    }

    static <T> Mono<T> guard(String service, Mono<T> call, Duration timeout) {
        return call.timeout(timeout)
                .onErrorMap(TimeoutException.class, error -> new ShopException(ErrorCode.DOWNSTREAM_TIMEOUT,
                        service + " did not answer in time.", error))
                .onErrorMap(WebClientRequestException.class,
                        error -> new DownstreamUnavailableException(service, error));
    }
}
