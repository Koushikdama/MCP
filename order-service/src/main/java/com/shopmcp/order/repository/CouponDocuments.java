package com.shopmcp.order.repository;

import static com.shopmcp.order.repository.DocumentValues.enumValue;
import static com.shopmcp.order.repository.DocumentValues.instant;
import static com.shopmcp.order.repository.DocumentValues.integer;
import static com.shopmcp.order.repository.DocumentValues.minorUnits;
import static com.shopmcp.order.repository.DocumentValues.money;
import static com.shopmcp.order.repository.DocumentValues.name;
import static com.shopmcp.order.repository.DocumentValues.string;
import static com.shopmcp.order.repository.DocumentValues.timestamp;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.entity.CouponType;
import com.shopmcp.order.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

final class CouponDocuments {

    static final String COLLECTION = "coupons";
    static final String REDEMPTIONS = "coupon_redemptions";
    static final String CODE = "code";
    static final String DESCRIPTION = "description";
    static final String TYPE = "type";
    static final String VALUE_MINOR = "valueMinor";
    static final String MAX_DISCOUNT_MINOR = "maxDiscountMinor";
    static final String MIN_SUBTOTAL_MINOR = "minSubtotalMinor";
    static final String STARTS_AT = "startsAt";
    static final String EXPIRES_AT = "expiresAt";
    static final String USAGE_LIMIT = "usageLimit";
    static final String PER_USER_LIMIT = "perUserLimit";
    static final String ACTIVE = "active";
    static final String USED_COUNT = "usedCount";
    static final String CREATED_BY = "createdBy";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String USER_ID = "userId";
    private static final String KEY_SEPARATOR = "_";

    private CouponDocuments() {
    }

    static DocumentReference coupon(Firestore firestore, String code) {
        return firestore.collection(COLLECTION).document(code);
    }

    static DocumentReference redemption(Firestore firestore, String code, String userId) {
        return firestore.collection(REDEMPTIONS).document(code + KEY_SEPARATOR + userId);
    }

    static Map<String, Object> toDocument(Coupon coupon) {
        Map<String, Object> document = rules(coupon);
        document.put(CODE, coupon.code());
        document.put(USED_COUNT, coupon.usedCount());
        document.put(CREATED_BY, coupon.createdBy());
        document.put(CREATED_AT, timestamp(coupon.createdAt()));
        return document;
    }

    static Map<String, Object> rules(Coupon coupon) {
        Map<String, Object> document = new HashMap<>();
        document.put(DESCRIPTION, coupon.description());
        document.put(TYPE, name(coupon.type()));
        document.put(VALUE_MINOR, minorUnits(coupon.value()));
        document.put(MAX_DISCOUNT_MINOR, minorUnits(coupon.maxDiscount()));
        document.put(MIN_SUBTOTAL_MINOR, minorUnits(coupon.minSubtotal()));
        document.put(STARTS_AT, timestamp(coupon.startsAt()));
        document.put(EXPIRES_AT, timestamp(coupon.expiresAt()));
        document.put(USAGE_LIMIT, coupon.usageLimit() == null ? null : coupon.usageLimit().longValue());
        document.put(PER_USER_LIMIT, (long) coupon.perUserLimit());
        document.put(ACTIVE, coupon.active());
        document.put(UPDATED_AT, timestamp(coupon.updatedAt()));
        return document;
    }

    static Coupon fromSnapshot(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        return new Coupon(string(data, CODE), string(data, DESCRIPTION), enumValue(data, TYPE, CouponType.class),
                money(data, VALUE_MINOR), money(data, MAX_DISCOUNT_MINOR), money(data, MIN_SUBTOTAL_MINOR),
                instant(data, STARTS_AT), instant(data, EXPIRES_AT),
                data.get(USAGE_LIMIT) == null ? null : integer(data, USAGE_LIMIT), integer(data, PER_USER_LIMIT),
                Boolean.TRUE.equals(data.get(ACTIVE)), usedCount(snapshot), string(data, CREATED_BY),
                instant(data, CREATED_AT), instant(data, UPDATED_AT));
    }

    static long usedCount(DocumentSnapshot snapshot) {
        return snapshot.exists() ? FirestoreValues.longValue(snapshot, USED_COUNT) : 0L;
    }
}
