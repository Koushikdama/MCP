package com.shopmcp.payment.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.payment.entity.Refund;
import com.shopmcp.payment.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;

final class RefundDocuments {

    static final String COLLECTION = "refunds";
    static final String KEY_GUARD_COLLECTION = "uniq_refund_idempotency_keys";
    static final String ID = "id";
    static final String PAYMENT_ID = "paymentId";
    static final String AMOUNT_MINOR = "amountMinor";
    static final String REASON = "reason";
    static final String IDEMPOTENCY_KEY = "idempotencyKey";
    static final String PROVIDER_REFERENCE = "providerReference";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String GUARD_REFUND_ID = "refundId";

    private RefundDocuments() {
    }

    static Map<String, Object> toDocument(Refund refund) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, refund.id());
        document.put(PAYMENT_ID, refund.paymentId());
        document.put(AMOUNT_MINOR, FirestoreValues.minorUnits(refund.amount()));
        document.put(REASON, refund.reason());
        document.put(IDEMPOTENCY_KEY, refund.idempotencyKey());
        document.put(PROVIDER_REFERENCE, refund.providerReference());
        document.put(CREATED_AT, FirestoreValues.timestamp(refund.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(refund.createdAt()));
        return document;
    }

    static Map<String, Object> keyGuard(String guardId, Refund refund) {
        Map<String, Object> guard = new HashMap<>();
        guard.put(ID, guardId);
        guard.put(GUARD_REFUND_ID, refund.id());
        guard.put(PAYMENT_ID, refund.paymentId());
        guard.put(CREATED_AT, FirestoreValues.timestamp(refund.createdAt()));
        guard.put(UPDATED_AT, FirestoreValues.timestamp(refund.createdAt()));
        return guard;
    }

    static Refund fromSnapshot(DocumentSnapshot snapshot) {
        return new Refund(
                snapshot.getString(ID),
                snapshot.getString(PAYMENT_ID),
                FirestoreValues.money(snapshot, AMOUNT_MINOR),
                snapshot.getString(REASON),
                snapshot.getString(IDEMPOTENCY_KEY),
                snapshot.getString(PROVIDER_REFERENCE),
                FirestoreValues.instant(snapshot, CREATED_AT));
    }
}
