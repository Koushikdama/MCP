package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.SupportQueryStatus;
import com.shopmcp.order.entity.SupportQueryType;
import java.time.Instant;
import java.util.List;

public record SupportQueryResponse(String id, SupportQueryType type, String subject, SupportQueryStatus status,
                                   String userId, String userName, String userEmail, String orderId,
                                   String orderNumber, int messageCount, List<SupportMessageResponse> messages,
                                   Instant closedAt, Instant createdAt, Instant updatedAt) {
}
