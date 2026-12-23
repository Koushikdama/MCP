package com.shopmcp.user.dto.response;

public record SessionStatusResponse(long tokensValidAfter, boolean disabled) {
}
