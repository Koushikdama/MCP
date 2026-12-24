package com.shopmcp.order.repository;

import static com.shopmcp.order.repository.DocumentValues.enumValue;
import static com.shopmcp.order.repository.DocumentValues.instant;
import static com.shopmcp.order.repository.DocumentValues.name;
import static com.shopmcp.order.repository.DocumentValues.string;
import static com.shopmcp.order.repository.DocumentValues.timestamp;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.order.entity.SupportAuthor;
import com.shopmcp.order.entity.SupportMessage;
import com.shopmcp.order.entity.SupportQuery;
import com.shopmcp.order.entity.SupportQueryStatus;
import com.shopmcp.order.entity.SupportQueryType;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

final class SupportQueryDocuments {

    static final String COLLECTION = "support_queries";
    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String USER_NAME = "userName";
    static final String USER_EMAIL = "userEmail";
    static final String TYPE = "type";
    static final String SUBJECT = "subject";
    static final String STATUS = "status";
    static final String ORDER_ID = "orderId";
    static final String ORDER_NUMBER = "orderNumber";
    static final String MESSAGES = "messages";
    static final String CLOSED_BY = "closedBy";
    static final String CLOSED_AT = "closedAt";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";
    static final String AUTHOR = "author";
    static final String AUTHOR_ID = "authorId";
    static final String TEXT = "text";

    private SupportQueryDocuments() {
    }

    static Map<String, Object> toDocument(SupportQuery query) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, query.id());
        document.put(USER_ID, query.userId());
        document.put(USER_NAME, query.userName());
        document.put(USER_EMAIL, query.userEmail());
        document.put(TYPE, name(query.type()));
        document.put(SUBJECT, query.subject());
        document.put(STATUS, name(query.status()));
        document.put(ORDER_ID, query.orderId());
        document.put(ORDER_NUMBER, query.orderNumber());
        document.put(MESSAGES, query.messages().stream().map(SupportQueryDocuments::message).toList());
        document.put(CLOSED_BY, query.closedBy());
        document.put(CLOSED_AT, timestamp(query.closedAt()));
        document.put(CREATED_AT, timestamp(query.createdAt()));
        document.put(UPDATED_AT, timestamp(query.updatedAt()));
        return document;
    }

    static SupportQuery fromSnapshot(DocumentSnapshot snapshot) {
        Map<String, Object> data = Objects.requireNonNull(snapshot.getData());
        return new SupportQuery(string(data, ID), string(data, USER_ID), string(data, USER_NAME),
                string(data, USER_EMAIL), enumValue(data, TYPE, SupportQueryType.class), string(data, SUBJECT),
                enumValue(data, STATUS, SupportQueryStatus.class), string(data, ORDER_ID),
                string(data, ORDER_NUMBER),
                DocumentValues.maps(data, MESSAGES).stream().map(SupportQueryDocuments::message).toList(),
                string(data, CLOSED_BY), instant(data, CLOSED_AT), instant(data, CREATED_AT),
                instant(data, UPDATED_AT));
    }

    private static Map<String, Object> message(SupportMessage message) {
        return Map.of(ID, message.id(), AUTHOR, message.author().name(), AUTHOR_ID, message.authorId(), TEXT,
                message.text(), CREATED_AT, timestamp(message.createdAt()));
    }

    private static SupportMessage message(Map<String, Object> data) {
        return new SupportMessage(string(data, ID), enumValue(data, AUTHOR, SupportAuthor.class),
                string(data, AUTHOR_ID), string(data, TEXT), instant(data, CREATED_AT));
    }
}
