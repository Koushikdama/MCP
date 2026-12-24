package com.shopmcp.product.mapper;

import com.shopmcp.product.dto.response.ReviewResponse;
import com.shopmcp.product.entity.Review;

public final class ReviewMapper {

    private ReviewMapper() {
    }

    public static ReviewResponse toPublic(Review review) {
        return new ReviewResponse(review.id(), review.productId(), null, null, null, review.authorName(),
                review.rating(), review.title(), review.comment(), null, null, review.createdAt(),
                review.updatedAt());
    }

    public static ReviewResponse toManaged(Review review) {
        return new ReviewResponse(review.id(), review.productId(), review.productName(), review.vendorId(), null,
                review.authorName(), review.rating(), review.title(), review.comment(), review.status().name(),
                review.hiddenReason(), review.createdAt(), review.updatedAt());
    }

    public static ReviewResponse toFull(Review review) {
        return new ReviewResponse(review.id(), review.productId(), review.productName(), review.vendorId(),
                review.userId(), review.authorName(), review.rating(), review.title(), review.comment(),
                review.status().name(), review.hiddenReason(), review.createdAt(), review.updatedAt());
    }
}
