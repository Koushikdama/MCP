package com.shopmcp.product.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.product.entity.Review;
import com.shopmcp.product.entity.ReviewStatus;
import com.shopmcp.product.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;

final class ReviewDocuments {

    static final String ID = "id";
    static final String PRODUCT_ID = "productId";
    static final String VENDOR_ID = "vendorId";
    static final String PRODUCT_NAME = "productName";
    static final String USER_ID = "userId";
    static final String AUTHOR_NAME = "authorName";
    static final String RATING = "rating";
    static final String TITLE = "title";
    static final String COMMENT = "comment";
    static final String STATUS = "status";
    static final String HIDDEN_REASON = "hiddenReason";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private ReviewDocuments() {
    }

    static Map<String, Object> toDocument(Review review) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, review.id());
        document.put(PRODUCT_ID, review.productId());
        document.put(VENDOR_ID, review.vendorId());
        document.put(PRODUCT_NAME, review.productName());
        document.put(USER_ID, review.userId());
        document.put(AUTHOR_NAME, review.authorName());
        document.put(RATING, (long) review.rating());
        document.put(TITLE, review.title());
        document.put(COMMENT, review.comment());
        document.put(STATUS, review.status().name());
        document.put(HIDDEN_REASON, review.hiddenReason());
        document.put(CREATED_AT, FirestoreValues.timestamp(review.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(review.updatedAt()));
        return document;
    }

    static Review fromSnapshot(DocumentSnapshot snapshot) {
        return new Review(snapshot.getString(ID),
                snapshot.getString(PRODUCT_ID),
                snapshot.getString(VENDOR_ID),
                snapshot.getString(PRODUCT_NAME),
                snapshot.getString(USER_ID),
                snapshot.getString(AUTHOR_NAME),
                FirestoreValues.integer(snapshot, RATING),
                snapshot.getString(TITLE),
                snapshot.getString(COMMENT),
                FirestoreValues.enumValue(snapshot, STATUS, ReviewStatus.class),
                snapshot.getString(HIDDEN_REASON),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT));
    }
}
