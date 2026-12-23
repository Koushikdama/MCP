package com.shopmcp.product.entity;

import java.time.Instant;

public record ProductImage(String id, String githubPath, String githubSha, String url, String contentType,
                           long sizeBytes, String altText, boolean primary, int displayOrder, Instant createdAt,
                           Instant updatedAt) {

    public ProductImage withPrimary(boolean newPrimary, Instant now) {
        if (primary == newPrimary) {
            return this;
        }
        return new ProductImage(id, githubPath, githubSha, url, contentType, sizeBytes, altText, newPrimary,
                displayOrder, createdAt, now);
    }
}
