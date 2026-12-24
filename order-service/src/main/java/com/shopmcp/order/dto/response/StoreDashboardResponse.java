package com.shopmcp.order.dto.response;

import java.util.List;

public record StoreDashboardResponse(StoreRefResponse store, PeriodResponse period, ProductCountsResponse products,
                                     StockCountsResponse stock, SalesResponse sales, long waitingToShip,
                                     List<String> unavailableSections) {
}
