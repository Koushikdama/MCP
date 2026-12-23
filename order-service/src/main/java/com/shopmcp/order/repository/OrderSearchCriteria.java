package com.shopmcp.order.repository;

import com.shopmcp.order.entity.OrderStatus;
import java.time.Instant;

public record OrderSearchCriteria(OrderStatus status, String userId, String vendorId, Instant from, Instant to) {
}
