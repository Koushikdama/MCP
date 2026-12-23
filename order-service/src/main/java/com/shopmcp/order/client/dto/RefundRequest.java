package com.shopmcp.order.client.dto;

import java.math.BigDecimal;

public record RefundRequest(BigDecimal amount, String reason, String idempotencyKey) {
}
