package com.shopmcp.product.entity;

import com.shopmcp.product.util.Ids;
import java.time.Instant;

public record WishlistItem(String id, String userId, String productId, String productName, Instant addedAt,
                           Instant lastNotifiedAt) {

    public static WishlistItem of(String userId, Product product, Instant now) {
        return new WishlistItem(idOf(userId, product.id()), userId, product.id(), product.name(), now, null);
    }

    public static String idOf(String userId, String productId) {
        return Ids.derived(userId, productId);
    }

    public boolean isNotifiable(Instant notifiedBefore) {
        return lastNotifiedAt == null || !lastNotifiedAt.isAfter(notifiedBefore);
    }
}
