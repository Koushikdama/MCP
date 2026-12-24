package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record FulfilmentResponse(String id, String orderId, String orderNumber, OrderStatus orderStatus,
                                 Instant placedAt, Instant confirmedAt, String vendorId, String userId,
                                 String productId, String productName, String imageUrl, String sku, int quantity,
                                 int returnedQuantity,
                                 BigDecimal unitPrice, BigDecimal lineTotal, String currency,
                                 FulfilmentStatus status, String carrier, String trackingNumber, Instant shippedAt,
                                 Instant deliveredAt, ShippingAddressResponse shippingAddress) {
}
