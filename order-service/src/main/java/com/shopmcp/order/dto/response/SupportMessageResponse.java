package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.SupportAuthor;
import java.time.Instant;

public record SupportMessageResponse(String id, SupportAuthor author, String authorId, String message,
                                     Instant createdAt) {
}
