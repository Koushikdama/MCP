package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.DownstreamProblem;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.ValidationException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

final class ClientResponses {

    private static final String INVALID_FILTER = "One or more filters are invalid.";

    private ClientResponses() {
    }

    static Mono<DownstreamProblem> problem(ClientResponse response) {
        return response.bodyToMono(DownstreamProblem.class)
                .onErrorResume(error -> Mono.just(DownstreamProblem.EMPTY))
                .defaultIfEmpty(DownstreamProblem.EMPTY);
    }

    static Throwable invalidFilter(DownstreamProblem problem) {
        String detail = problem.detail() == null ? INVALID_FILTER : problem.detail();
        return new ValidationException(detail, List.of());
    }

    static boolean is(HttpStatusCode code, HttpStatus expected) {
        return code.value() == expected.value();
    }

    static boolean isInternalServerError(HttpStatusCode code) {
        return is(code, HttpStatus.INTERNAL_SERVER_ERROR);
    }

    static Mono<Throwable> unavailable(String service, ClientResponse response) {
        return response.createException()
                .map(exception -> new DownstreamUnavailableException(service, exception));
    }
}
