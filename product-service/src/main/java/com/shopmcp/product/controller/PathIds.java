package com.shopmcp.product.controller;

import com.shopmcp.product.exception.ValidationException;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;

final class PathIds {

    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final String INVALID_UUID = "must be a valid UUID";

    private PathIds() {
    }

    static Mono<String> uuid(String field, String value) {
        return UUID_PATTERN.matcher(value).matches()
                ? Mono.just(value)
                : Mono.error(new ValidationException(field, INVALID_UUID, value));
    }
}
