package com.shopmcp.order.dto.response;

import java.math.BigDecimal;

public record BalanceResponse(String vendorId, String storeName, String currency, BigDecimal commissionPercent,
                              BigDecimal owedNow, BigDecimal pending, BigDecimal paidOut,
                              BigDecimal commissionTotal) {
}
