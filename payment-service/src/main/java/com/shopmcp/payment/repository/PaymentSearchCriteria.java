package com.shopmcp.payment.repository;

import com.shopmcp.payment.entity.PaymentStatus;
import java.time.Instant;

public record PaymentSearchCriteria(PaymentStatus status, String orderId, String userId, Instant from, Instant to) {
}
