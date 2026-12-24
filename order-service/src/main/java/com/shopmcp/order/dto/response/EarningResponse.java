package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.EarningStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record EarningResponse(String id, String vendorId, String orderId, String orderNumber, String productName,
                              BigDecimal gross, BigDecimal commissionPercent, BigDecimal commission, BigDecimal net,
                              String currency, EarningStatus status, Instant availableAt, String payoutId,
                              Instant createdAt) {
}
