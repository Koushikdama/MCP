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
import com.shopmcp.order.entity.ChangedByRole;
import com.shopmcp.order.entity.ReturnReason;
import com.shopmcp.order.entity.ReturnRequest;
import com.shopmcp.order.entity.ReturnStatus;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

final class ReturnDocuments {

    static final String COLLECTION = "returns";
    static final String ID = "id";
    static final String ORDER_ID = "orderId";
    static final String ORDER_NUMBER = "orderNumber";
    static final String ITEM_ID = "itemId";
    static final String USER_ID = "userId";
    static final String VENDOR_ID = "vendorId";
    static final String PRODUCT_ID = "productId";
    static final String PRODUCT_NAME = "productName";
    static final String PAYMENT_ID = "paymentId";
    static final String QUANTITY = "quantity";
    static final String REASON = "reason";
    static final String COMMENT = "comment";
    static final String STATUS = "status";
    static final String REFUND_AMOUNT_MINOR = "refundAmountMinor";
    static final String CURRENCY = "currency";
    static final String RESTOCK = "restock";
    static final String DECISION_NOTE = "decisionNote";
    static final String DECIDED_BY = "decidedBy";
    static final String DECIDED_BY_ROLE = "decidedByRole";
    static final String REQUESTED_AT = "requestedAt";
    static final String DECIDED_AT = "decidedAt";
    static final String COMPLETED_AT = "completedAt";
    static final String UPDATED_AT = "updatedAt";

    private ReturnDocuments() {
    }

    static Map<String, Object> toDocument(ReturnRequest request) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, request.id());
        document.put(ORDER_ID, request.orderId());
        document.put(ORDER_NUMBER, request.orderNumber());
        document.put(ITEM_ID, request.itemId());
        document.put(USER_ID, request.userId());
        document.put(VENDOR_ID, request.vendorId());
        document.put(PRODUCT_ID, request.productId());
        document.put(PRODUCT_NAME, request.productName());
        document.put(PAYMENT_ID, request.paymentId());
        document.put(QUANTITY, (long) request.quantity());
        document.put(REASON, name(request.reason()));
        document.put(COMMENT, request.comment());
        document.put(STATUS, name(request.status()));
        document.put(REFUND_AMOUNT_MINOR, minorUnits(request.refundAmount()));
        document.put(CURRENCY, request.currency());
        document.put(RESTOCK, request.restock());
        document.put(DECISION_NOTE, request.decisionNote());
        document.put(DECIDED_BY, request.decidedBy());
        document.put(DECIDED_BY_ROLE, name(request.decidedByRole()));
        document.put(REQUESTED_AT, timestamp(request.requestedAt()));
        document.put(DECIDED_AT, timestamp(request.decidedAt()));
        document.put(COMPLETED_AT, timestamp(request.completedAt()));
        document.put(UPDATED_AT, timestamp(request.updatedAt()));
        return document;
    }

    static ReturnRequest fromSnapshot(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        return new ReturnRequest(string(data, ID), string(data, ORDER_ID), string(data, ORDER_NUMBER),
                string(data, ITEM_ID), string(data, USER_ID), string(data, VENDOR_ID), string(data, PRODUCT_ID),
                string(data, PRODUCT_NAME), string(data, PAYMENT_ID), integer(data, QUANTITY),
                enumValue(data, REASON, ReturnReason.class), string(data, COMMENT),
                enumValue(data, STATUS, ReturnStatus.class), money(data, REFUND_AMOUNT_MINOR),
                string(data, CURRENCY), Boolean.TRUE.equals(data.get(RESTOCK)), string(data, DECISION_NOTE),
                string(data, DECIDED_BY), enumValue(data, DECIDED_BY_ROLE, ChangedByRole.class),
                instant(data, REQUESTED_AT), instant(data, DECIDED_AT), instant(data, COMPLETED_AT),
                instant(data, UPDATED_AT));
    }
}
