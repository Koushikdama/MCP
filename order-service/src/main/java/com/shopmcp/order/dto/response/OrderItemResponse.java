package com.shopmcp.order.dto.response;

import com.shopmcp.order.entity.FulfilmentStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record OrderItemResponse(String id, String productId, String vendorId, String sku, String productName,
                                String imageUrl, BigDecimal unitPrice, int quantity, BigDecimal lineTotal,
                                FulfilmentStatus fulfilmentStatus, String carrier, String trackingNumber,
                                Instant shippedAt, Instant deliveredAt) {
}
