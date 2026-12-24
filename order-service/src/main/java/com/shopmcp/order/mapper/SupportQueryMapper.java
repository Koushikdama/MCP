package com.shopmcp.order.mapper;

import com.shopmcp.order.dto.response.SupportMessageResponse;
import com.shopmcp.order.dto.response.SupportQueryResponse;
import com.shopmcp.order.entity.SupportQuery;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class SupportQueryMapper {

    public SupportQueryResponse toResponse(SupportQuery query) {
        return response(query, false, messages(query, false));
    }

    public SupportQueryResponse toFullResponse(SupportQuery query) {
        return response(query, true, messages(query, true));
    }

    public SupportQueryResponse toSummary(SupportQuery query) {
        return response(query, false, null);
    }

    public SupportQueryResponse toFullSummary(SupportQuery query) {
        return response(query, true, null);
    }

    private static SupportQueryResponse response(SupportQuery query, boolean full,
                                                 List<SupportMessageResponse> messages) {
        return new SupportQueryResponse(query.id(), query.type(), query.subject(), query.status(),
                full ? query.userId() : null, full ? query.userName() : null, full ? query.userEmail() : null,
                query.orderId(), query.orderNumber(), query.messages().size(), messages, query.closedAt(),
                query.createdAt(), query.updatedAt());
    }

    private static List<SupportMessageResponse> messages(SupportQuery query, boolean full) {
        return query.messages().stream()
                .map(message -> new SupportMessageResponse(message.id(), message.author(),
                        full ? message.authorId() : null, message.text(), message.createdAt()))
                .toList();
    }
}
