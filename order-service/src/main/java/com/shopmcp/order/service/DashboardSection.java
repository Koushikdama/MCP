package com.shopmcp.order.service;

import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import java.util.List;
import java.util.stream.Stream;
import reactor.core.publisher.Mono;

record DashboardSection<T>(String name, T value, boolean unavailable) {

    static <T> Mono<DashboardSection<T>> load(String name, Mono<T> source) {
        return source.map(value -> new DashboardSection<>(name, value, false))
                .onErrorResume(DashboardSection::isDownstreamFailure,
                        error -> Mono.just(new DashboardSection<>(name, null, true)));
    }

    static <T> Mono<DashboardSection<T>> loadIf(boolean permitted, String name, Mono<T> source) {
        return permitted ? load(name, source) : Mono.just(new DashboardSection<>(name, null, false));
    }

    static List<String> namesOfUnavailable(DashboardSection<?>... sections) {
        return Stream.of(sections).filter(DashboardSection::unavailable).map(DashboardSection::name).toList();
    }

    private static boolean isDownstreamFailure(Throwable error) {
        return error instanceof DownstreamUnavailableException || error instanceof DownstreamTimeoutException;
    }
}
