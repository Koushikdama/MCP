package com.shopmcp.order.entity;

import java.time.Instant;

public record SupportMessage(String id, SupportAuthor author, String authorId, String text, Instant createdAt) {
}
