package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.FulfilmentStatus;
import java.math.BigDecimal;

public record StatusSalesResponse(FulfilmentStatus status, long orderLines, long units, BigDecimal amount) {
}
