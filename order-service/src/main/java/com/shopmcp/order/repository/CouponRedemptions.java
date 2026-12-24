package com.shopmcp.order.repository;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.order.entity.Coupon;
import com.shopmcp.order.entity.CouponRejection;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.exception.CouponNotApplicableException;
import java.util.List;
import java.util.Map;

final class CouponRedemptions {

    private static final int COUPON = 0;
    private static final int REDEMPTION = 1;

    private CouponRedemptions() {
    }

    static List<DocumentReference> references(Firestore firestore, Order order) {
        if (order.getCouponCode() == null) {
            return List.of();
        }
        return List.of(CouponDocuments.coupon(firestore, order.getCouponCode()),
                CouponDocuments.redemption(firestore, order.getCouponCode(), order.getUserId()));
    }

    static void redeem(Transaction transaction, Order order, List<DocumentSnapshot> snapshots) {
        if (snapshots.isEmpty()) {
            return;
        }
        DocumentSnapshot couponSnapshot = snapshots.get(COUPON);
        DocumentSnapshot redemptionSnapshot = snapshots.get(REDEMPTION);
        if (!couponSnapshot.exists()) {
            throw new CouponNotApplicableException(CouponRejection.UNKNOWN);
        }
        Coupon coupon = CouponDocuments.fromSnapshot(couponSnapshot);
        long usedByCustomer = CouponDocuments.usedCount(redemptionSnapshot);
        coupon.rejection(order.getSubtotal(), usedByCustomer, order.getCreatedAt()).ifPresent(rejection -> {
            throw new CouponNotApplicableException(rejection);
        });
        if (coupon.discountFor(order.getSubtotal()).compareTo(order.getDiscount()) != 0) {
            throw new CouponNotApplicableException(CouponRejection.CHANGED);
        }
        transaction.update(couponSnapshot.getReference(), CouponDocuments.USED_COUNT, FieldValue.increment(1));
        transaction.set(redemptionSnapshot.getReference(), Map.of(CouponDocuments.CODE, coupon.code(),
                CouponDocuments.USER_ID, order.getUserId(), CouponDocuments.USED_COUNT, usedByCustomer + 1,
                CouponDocuments.UPDATED_AT, DocumentValues.timestamp(order.getCreatedAt())));
    }

    static void release(Firestore firestore, Transaction transaction, Order order) {
        references(firestore, order).forEach(reference ->
                transaction.update(reference, CouponDocuments.USED_COUNT, FieldValue.increment(-1)));
    }
}
