package com.shopmcp.payment.service;

import reactor.core.publisher.Mono;

final class Detached {

    private static final boolean SUPPRESS_CANCEL = true;

    private Detached() {
    }

    static <T> Mono<T> run(Mono<T> work) {
        return Mono.deferContextual(context ->
                Mono.fromFuture(work.contextWrite(context).toFuture(), SUPPRESS_CANCEL));
    }
}
