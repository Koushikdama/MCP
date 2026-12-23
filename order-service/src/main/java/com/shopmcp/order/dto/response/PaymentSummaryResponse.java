package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.PaymentStatusSnapshot;

public record PaymentSummaryResponse(String paymentId, PaymentStatusSnapshot status) {
}
