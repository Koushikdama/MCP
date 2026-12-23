package com.shopmcp.cart.dto.response;

import java.time.Instant;

public record CartLineDto(String productId, int quantity, Instant addedAt) {
}
