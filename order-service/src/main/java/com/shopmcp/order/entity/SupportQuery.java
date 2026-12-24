package com.shopmcp.order.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public record SupportQuery(String id, String userId, String userName, String userEmail, SupportQueryType type,
                           String subject, SupportQueryStatus status, String orderId, String orderNumber,
                           List<SupportMessage> messages, String closedBy, Instant closedAt, Instant createdAt,
                           Instant updatedAt) {

    public SupportQuery {
        messages = List.copyOf(messages);
    }

    public boolean isClosed() {
        return status == SupportQueryStatus.CLOSED;
    }

    public boolean belongsTo(String candidateUserId) {
        return userId.equals(candidateUserId);
    }

    public SupportQuery withMessage(SupportMessage message) {
        SupportQueryStatus next = message.author() == SupportAuthor.STAFF
                ? SupportQueryStatus.ANSWERED
                : SupportQueryStatus.OPEN;
        List<SupportMessage> thread = new ArrayList<>(messages);
        thread.add(message);
        return new SupportQuery(id, userId, userName, userEmail, type, subject, next, orderId, orderNumber, thread,
                closedBy, closedAt, createdAt, message.createdAt());
    }

    public SupportQuery closed(String staffId, Instant now) {
        return new SupportQuery(id, userId, userName, userEmail, type, subject, SupportQueryStatus.CLOSED, orderId,
                orderNumber, messages, staffId, now, createdAt, now);
    }
}
