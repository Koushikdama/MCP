package com.shopmcp.payment.controller;

import com.shopmcp.payment.exception.ValidationException;
import com.shopmcp.payment.validation.ValidationPatterns;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;

final class PathIds {

    private static final Pattern UUID = Pattern.compile(ValidationPatterns.UUID);
    private static final String MESSAGE = "must match \"" + ValidationPatterns.UUID + "\"";

    private PathIds() {
    }

    static Mono<String> uuid(String name, String value) {
        return UUID.matcher(value).matches()
                ? Mono.just(value)
                : Mono.error(() -> new ValidationException(name, MESSAGE, value));
    }
}
