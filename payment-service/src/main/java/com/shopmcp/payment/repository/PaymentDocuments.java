package com.shopmcp.payment.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.Payment;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import com.shopmcp.payment.entity.PaymentStatus;
import com.shopmcp.payment.repository.support.FirestoreValues;
import java.util.HashMap;
import java.util.Map;

final class PaymentDocuments {

    static final String COLLECTION = "payments";
    static final String KEY_GUARD_COLLECTION = "uniq_payment_idempotency_keys";
    static final String ID = "id";
    static final String ORDER_ID = "orderId";
    static final String USER_ID = "userId";
    static final String AMOUNT_MINOR = "amountMinor";
    static final String CURRENCY = "currency";
    static final String METHOD = "method";
    static final String STATUS = "status";
    static final String FAILURE_CODE = "failureCode";
    static final String FAILURE_REASON = "failureReason";
    static final String PROVIDER_REFERENCE = "providerReference";
    static final String CARD_BRAND = "cardBrand";
    static final String CARD_LAST4 = "cardLast4";
    static final String UPI_ID_MASKED = "upiIdMasked";
    static final String IDEMPOTENCY_KEY = "idempotencyKey";
    static final String REFUNDED_AMOUNT_MINOR = "refundedAmountMinor";
    static final String REFUNDED_AT = "refundedAt";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String VERSION = "version";
    static final String GUARD_PAYMENT_ID = "paymentId";

    private PaymentDocuments() {
    }

    static Map<String, Object> toDocument(Payment payment) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, payment.id());
        document.put(ORDER_ID, payment.orderId());
        document.put(USER_ID, payment.userId());
        document.put(AMOUNT_MINOR, FirestoreValues.minorUnits(payment.amount()));
        document.put(CURRENCY, payment.currency());
        document.put(METHOD, name(payment.method()));
        document.put(STATUS, name(payment.status()));
        document.put(FAILURE_CODE, name(payment.failureCode()));
        document.put(FAILURE_REASON, payment.failureReason());
        document.put(PROVIDER_REFERENCE, payment.providerReference());
        document.put(CARD_BRAND, name(payment.cardBrand()));
        document.put(CARD_LAST4, payment.cardLast4());
        document.put(UPI_ID_MASKED, payment.upiIdMasked());
        document.put(IDEMPOTENCY_KEY, payment.idempotencyKey());
        document.put(REFUNDED_AMOUNT_MINOR, FirestoreValues.minorUnits(payment.refundedAmount()));
        document.put(REFUNDED_AT, FirestoreValues.timestamp(payment.refundedAt()));
        document.put(CREATED_AT, FirestoreValues.timestamp(payment.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(payment.updatedAt()));
        document.put(VERSION, payment.version());
        return document;
    }

    static Map<String, Object> refundUpdate(Payment refunded) {
        Map<String, Object> update = new HashMap<>();
        update.put(STATUS, name(refunded.status()));
        update.put(REFUNDED_AMOUNT_MINOR, FirestoreValues.minorUnits(refunded.refundedAmount()));
        update.put(REFUNDED_AT, FirestoreValues.timestamp(refunded.refundedAt()));
        update.put(UPDATED_AT, FirestoreValues.timestamp(refunded.updatedAt()));
        update.put(VERSION, refunded.version());
        return update;
    }

    static Map<String, Object> keyGuard(String guardId, Payment payment) {
        Map<String, Object> guard = new HashMap<>();
        guard.put(ID, guardId);
        guard.put(GUARD_PAYMENT_ID, payment.id());
        guard.put(CREATED_AT, FirestoreValues.timestamp(payment.createdAt()));
        guard.put(UPDATED_AT, FirestoreValues.timestamp(payment.createdAt()));
        return guard;
    }

    static Payment fromSnapshot(DocumentSnapshot snapshot) {
        return new Payment(
                snapshot.getString(ID),
                snapshot.getString(ORDER_ID),
                snapshot.getString(USER_ID),
                FirestoreValues.money(snapshot, AMOUNT_MINOR),
                snapshot.getString(CURRENCY),
                FirestoreValues.enumValue(snapshot, METHOD, PaymentMethod.class),
                FirestoreValues.enumValue(snapshot, STATUS, PaymentStatus.class),
                FirestoreValues.enumValue(snapshot, FAILURE_CODE, PaymentFailureCode.class),
                snapshot.getString(FAILURE_REASON),
                snapshot.getString(PROVIDER_REFERENCE),
                FirestoreValues.enumValue(snapshot, CARD_BRAND, CardBrand.class),
                snapshot.getString(CARD_LAST4),
                snapshot.getString(UPI_ID_MASKED),
                snapshot.getString(IDEMPOTENCY_KEY),
                FirestoreValues.money(snapshot, REFUNDED_AMOUNT_MINOR),
                FirestoreValues.instant(snapshot, REFUNDED_AT),
                FirestoreValues.instant(snapshot, CREATED_AT),
                FirestoreValues.instant(snapshot, UPDATED_AT),
                FirestoreValues.longValue(snapshot, VERSION));
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
