package com.shopmcp.order.dto.response;

import java.time.Instant;

public record PeriodResponse(Instant from, Instant to) {
}
