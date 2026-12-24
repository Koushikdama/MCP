package com.shopmcp.order.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record SalesResponse(String currency, long orderLines, long unitsSold, BigDecimal revenue,
                            List<StatusSalesResponse> byStatus) {
}
