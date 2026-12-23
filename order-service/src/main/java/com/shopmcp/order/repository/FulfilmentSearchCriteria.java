package com.shopmcp.order.repository;

import com.shopmcp.order.entity.FulfilmentStatus;
import java.time.Instant;

public record FulfilmentSearchCriteria(String vendorId, String orderId, FulfilmentStatus status, Instant from,
                                       Instant to) {
}
