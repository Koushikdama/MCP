package com.shopmcp.product.dto.response;

import java.time.Instant;

public record ProductImageResponse(String id, String url, String contentType, long sizeBytes, String altText,
                                   boolean primary, int displayOrder, Instant createdAt) {
}
