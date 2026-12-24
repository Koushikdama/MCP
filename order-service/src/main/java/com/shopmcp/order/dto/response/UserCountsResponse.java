package com.shopmcp.order.dto.response;

public record UserCountsResponse(long total, long active, long disabled, long createdInPeriod) {
}
