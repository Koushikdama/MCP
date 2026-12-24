package com.shopmcp.order.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

public record PayoutResponse(String id, String vendorId, BigDecimal amount, BigDecimal gross, BigDecimal commission,
                             String currency, int earningCount, String reference, String note, String paidBy,
                             Instant createdAt) {
}
