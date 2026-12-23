package com.shopmcp.order.service;

import com.shopmcp.order.entity.FulfilmentStatus;
import java.time.Instant;

public record FulfilmentFilter(String vendorId, String orderId, FulfilmentStatus status, Instant from, Instant to) {
}
