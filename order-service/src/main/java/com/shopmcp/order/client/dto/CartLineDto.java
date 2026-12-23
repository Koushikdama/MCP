package com.shopmcp.order.client.dto;

import java.time.Instant;

public record CartLineDto(String productId, int quantity, Instant addedAt) {
}
