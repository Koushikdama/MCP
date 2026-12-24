package com.shopmcp.order.repository;

import static com.shopmcp.order.repository.DocumentValues.enumValue;
import static com.shopmcp.order.repository.DocumentValues.instant;
import static com.shopmcp.order.repository.DocumentValues.integer;
import static com.shopmcp.order.repository.DocumentValues.minorUnits;
import static com.shopmcp.order.repository.DocumentValues.money;
import static com.shopmcp.order.repository.DocumentValues.name;
import static com.shopmcp.order.repository.DocumentValues.string;
import static com.shopmcp.order.repository.DocumentValues.timestamp;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.order.entity.EarningStatus;
import com.shopmcp.order.entity.Payout;
import com.shopmcp.order.entity.VendorAccount;
import com.shopmcp.order.entity.VendorEarning;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

final class EarningDocuments {

    static final String EARNINGS = "vendor_earnings";
    static final String ACCOUNTS = "vendor_accounts";
    static final String PAYOUTS = "payouts";
    static final String ID = "id";
    static final String VENDOR_ID = "vendorId";
    static final String ORDER_ID = "orderId";
    static final String ORDER_NUMBER = "orderNumber";
    static final String PRODUCT_NAME = "productName";
    static final String GROSS_MINOR = "grossMinor";
    static final String COMMISSION_PERCENT_MINOR = "commissionPercentMinor";
    static final String COMMISSION_MINOR = "commissionMinor";
    static final String NET_MINOR = "netMinor";
    static final String CURRENCY = "currency";
    static final String STATUS = "status";
    static final String AVAILABLE_AT = "availableAt";
    static final String PAYOUT_ID = "payoutId";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String UNPAID_MINOR = "unpaidMinor";
    static final String PAID_MINOR = "paidMinor";
    static final String AMOUNT_MINOR = "amountMinor";
    static final String EARNING_COUNT = "earningCount";
    static final String REFERENCE = "reference";
    static final String NOTE = "note";
    static final String PAID_BY = "paidBy";

    private EarningDocuments() {
    }

    static Map<String, Object> toDocument(VendorEarning earning) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, earning.id());
        document.put(VENDOR_ID, earning.vendorId());
        document.put(ORDER_ID, earning.orderId());
        document.put(ORDER_NUMBER, earning.orderNumber());
        document.put(PRODUCT_NAME, earning.productName());
        document.put(GROSS_MINOR, minorUnits(earning.gross()));
        document.put(COMMISSION_PERCENT_MINOR, minorUnits(earning.commissionPercent()));
        document.put(COMMISSION_MINOR, minorUnits(earning.commission()));
        document.put(NET_MINOR, minorUnits(earning.net()));
        document.put(CURRENCY, earning.currency());
        document.put(STATUS, name(earning.status()));
        document.put(AVAILABLE_AT, timestamp(earning.availableAt()));
        document.put(PAYOUT_ID, earning.payoutId());
        document.put(CREATED_AT, timestamp(earning.createdAt()));
        document.put(UPDATED_AT, timestamp(earning.updatedAt()));
        return document;
    }

    static VendorEarning earning(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        return new VendorEarning(string(data, ID), string(data, VENDOR_ID), string(data, ORDER_ID),
                string(data, ORDER_NUMBER), string(data, PRODUCT_NAME), money(data, GROSS_MINOR),
                money(data, COMMISSION_PERCENT_MINOR), money(data, COMMISSION_MINOR), money(data, NET_MINOR),
                string(data, CURRENCY), enumValue(data, STATUS, EarningStatus.class), instant(data, AVAILABLE_AT),
                string(data, PAYOUT_ID), instant(data, CREATED_AT), instant(data, UPDATED_AT));
    }

    static VendorAccount account(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        return new VendorAccount(string(data, VENDOR_ID), DocumentValues.moneyOrZero(data, UNPAID_MINOR),
                DocumentValues.moneyOrZero(data, PAID_MINOR), DocumentValues.moneyOrZero(data, COMMISSION_MINOR),
                instant(data, UPDATED_AT));
    }

    static Map<String, Object> toDocument(Payout payout) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, payout.id());
        document.put(VENDOR_ID, payout.vendorId());
        document.put(AMOUNT_MINOR, minorUnits(payout.amount()));
        document.put(GROSS_MINOR, minorUnits(payout.gross()));
        document.put(COMMISSION_MINOR, minorUnits(payout.commission()));
        document.put(CURRENCY, payout.currency());
        document.put(EARNING_COUNT, (long) payout.earningCount());
        document.put(REFERENCE, payout.reference());
        document.put(NOTE, payout.note());
        document.put(PAID_BY, payout.paidBy());
        document.put(CREATED_AT, timestamp(payout.createdAt()));
        return document;
    }

    static Payout payout(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        return new Payout(string(data, ID), string(data, VENDOR_ID), money(data, AMOUNT_MINOR),
                money(data, GROSS_MINOR), money(data, COMMISSION_MINOR), string(data, CURRENCY),
                integer(data, EARNING_COUNT), string(data, REFERENCE), string(data, NOTE), string(data, PAID_BY),
                instant(data, CREATED_AT));
    }
}
