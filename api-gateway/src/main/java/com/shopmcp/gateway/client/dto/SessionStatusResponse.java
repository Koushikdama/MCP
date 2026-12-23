package com.shopmcp.gateway.client.dto;

public record SessionStatusResponse(long tokensValidAfter, boolean disabled) {
}
