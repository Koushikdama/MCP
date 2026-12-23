package com.shopmcp.product.dto.response;

import java.time.Instant;
import java.util.List;

public record CategoryResponse(String id, String parentId, String name, String slug, String description,
                               int displayOrder, boolean active, List<CategoryResponse> children,
                               List<CategoryRefResponse> breadcrumb, Instant createdAt, Instant updatedAt) {
}
