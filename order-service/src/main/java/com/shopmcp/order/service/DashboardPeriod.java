package com.shopmcp.order.service;

import com.shopmcp.order.dto.response.PeriodResponse;
import com.shopmcp.order.exception.ValidationException;
import java.time.Duration;
import java.time.Instant;

public record DashboardPeriod(Instant from, Instant to) {

    private static final Duration DEFAULT_LENGTH = Duration.ofDays(30);
    private static final String TO = "to";
    private static final String ORDER_MESSAGE = "must be after from";

    static DashboardPeriod of(Instant from, Instant to, Instant now) {
        Instant end = to == null ? now : to;
        Instant start = from == null ? end.minus(DEFAULT_LENGTH) : from;
        if (!start.isBefore(end)) {
            throw new ValidationException(TO, ORDER_MESSAGE, end);
        }
        return new DashboardPeriod(start, end);
    }

    PeriodResponse toResponse() {
        return new PeriodResponse(from, to);
    }
}
