package com.shopmcp.user.dto.response;

public record UserCountsResponse(long total, long active, long disabled, long createdInPeriod) {
}
