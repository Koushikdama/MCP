package com.shopmcp.product.entity;

import java.time.Instant;

public record Category(String id, String parentId, String name, String slug, String description, int displayOrder,
                       boolean active, Instant createdAt, Instant updatedAt) {

    public boolean isTopLevel() {
        return parentId == null;
    }

    public boolean isChildOf(String candidateParentId) {
        return parentId != null && parentId.equals(candidateParentId);
    }
}
