package com.shopmcp.order.repository;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.SetOptions;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.order.entity.Payout;
import com.shopmcp.order.entity.VendorEarning;
import com.shopmcp.order.util.Money;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class EarningWrites {

    private EarningWrites() {
    }

    static DocumentReference reference(Firestore firestore, String earningId) {
        return firestore.collection(EarningDocuments.EARNINGS).document(earningId);
    }

    static void create(Firestore firestore, Transaction transaction, VendorEarning earning) {
        transaction.create(reference(firestore, earning.id()), EarningDocuments.toDocument(earning));
        changeAccount(firestore, transaction, earning.vendorId(), Money.toMinorUnits(earning.net()), 0,
                Money.toMinorUnits(earning.commission()), earning.updatedAt());
    }

    static void replace(Firestore firestore, Transaction transaction, VendorEarning before, VendorEarning after) {
        transaction.set(reference(firestore, after.id()), EarningDocuments.toDocument(after));
        long netChange = Money.toMinorUnits(after.net().subtract(before.net()));
        long commissionChange = Money.toMinorUnits(after.commission().subtract(before.commission()));
        if (netChange != 0 || commissionChange != 0) {
            changeAccount(firestore, transaction, after.vendorId(), netChange, 0, commissionChange,
                    after.updatedAt());
        }
    }

    static void pay(Firestore firestore, Transaction transaction, Payout payout, List<VendorEarning> earnings) {
        transaction.create(firestore.collection(EarningDocuments.PAYOUTS).document(payout.id()),
                EarningDocuments.toDocument(payout));
        earnings.forEach(earning -> transaction.set(reference(firestore, earning.id()),
                EarningDocuments.toDocument(earning.paid(payout.id(), payout.createdAt()))));
        long amount = Money.toMinorUnits(payout.amount());
        changeAccount(firestore, transaction, payout.vendorId(), -amount, amount, 0, payout.createdAt());
    }

    private static void changeAccount(Firestore firestore, Transaction transaction, String vendorId, long unpaid,
                                      long paid, long commission, Instant now) {
        transaction.set(firestore.collection(EarningDocuments.ACCOUNTS).document(vendorId),
                Map.of(EarningDocuments.VENDOR_ID, vendorId,
                        EarningDocuments.UNPAID_MINOR, FieldValue.increment(unpaid),
                        EarningDocuments.PAID_MINOR, FieldValue.increment(paid),
                        EarningDocuments.COMMISSION_MINOR, FieldValue.increment(commission),
                        EarningDocuments.UPDATED_AT, DocumentValues.timestamp(now)),
                SetOptions.merge());
    }
}
