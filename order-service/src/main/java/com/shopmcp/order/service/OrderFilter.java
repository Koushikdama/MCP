package com.shopmcp.order.service;

import com.shopmcp.order.entity.OrderStatus;
import java.time.Instant;

public record OrderFilter(OrderStatus status, String userId, String vendorId, Instant from, Instant to) {

    public static OrderFilter byStatus(OrderStatus status) {
        return new OrderFilter(status, null, null, null, null);
    }
}
