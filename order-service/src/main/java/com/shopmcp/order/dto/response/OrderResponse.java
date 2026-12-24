package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.CancellationReason;
import com.shopmcp.order.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record OrderResponse(String id, String orderNumber, String userId, OrderStatus status,
                            CancellationReason cancellationReason, BigDecimal subtotal, String couponCode,
                            BigDecimal discount, BigDecimal shippingFee,
                            BigDecimal totalAmount, String currency, int itemCount, List<OrderItemResponse> items,
                            ShippingAddressResponse shippingAddress, PaymentSummaryResponse payment,
                            String reservationId, String note, Instant expiresAt, Instant confirmedAt,
                            Instant shippedAt, Instant deliveredAt, Instant cancelledAt, Instant createdAt,
                            Instant updatedAt, List<StatusHistoryResponse> statusHistory) {
}
