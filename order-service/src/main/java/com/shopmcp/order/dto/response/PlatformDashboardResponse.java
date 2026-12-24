package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.OrderStatus;
import java.util.List;
import java.util.Map;

public record PlatformDashboardResponse(PeriodResponse period, UserCountsResponse users, VendorCountsResponse vendors,
                                        ProductCountsResponse products, StockCountsResponse stock,
                                        Map<OrderStatus, Long> orders, SalesResponse sales,
                                        List<String> unavailableSections) {
}
