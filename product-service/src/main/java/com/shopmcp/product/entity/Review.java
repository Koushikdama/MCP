package com.shopmcp.product.entity;

import com.shopmcp.product.util.Ids;
import java.time.Instant;

public record Review(String id, String productId, String vendorId, String productName, String userId,
                     String authorName, int rating, String title, String comment, ReviewStatus status,
                     String hiddenReason, Instant createdAt, Instant updatedAt) {

    public static String idOf(String userId, String productId) {
        return Ids.derived(userId, productId);
    }

    public boolean isHidden() {
        return status == ReviewStatus.HIDDEN;
    }

    public ProductRating contribution() {
        return isHidden() ? ProductRating.NONE : new ProductRating(rating, 1L);
    }

    public Review withContent(int newRating, String newTitle, String newComment, Instant now) {
        return new Review(id, productId, vendorId, productName, userId, authorName, newRating, newTitle, newComment,
                status, hiddenReason, createdAt, now);
    }

    public Review withStatus(ReviewStatus newStatus, String reason, Instant now) {
        return new Review(id, productId, vendorId, productName, userId, authorName, rating, title, comment,
                newStatus, newStatus == ReviewStatus.HIDDEN ? reason : null, createdAt, now);
    }
}
