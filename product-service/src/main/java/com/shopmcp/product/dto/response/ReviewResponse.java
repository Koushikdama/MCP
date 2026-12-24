package com.shopmcp.product.dto.response;

import java.time.Instant;

public record ReviewResponse(String id, String productId, String productName, String vendorId, String userId,
                             String authorName, int rating, String title, String comment, String status,
                             String hiddenReason, Instant createdAt, Instant updatedAt) {
}
