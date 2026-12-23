package com.shopmcp.user.client.dto;

public record SessionValidity(long tokensValidAfterEpochSeconds, boolean disabled) {
}
