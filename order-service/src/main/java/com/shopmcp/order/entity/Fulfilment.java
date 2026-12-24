package com.shopmcp.order.entity;

import java.math.BigDecimal;
import java.time.Instant;

public record Fulfilment(String id, String orderId, String orderNumber, OrderStatus orderStatus, String userId,
                         String vendorId, String productId, String sku, String productName, String imageUrl,
                         BigDecimal unitPrice, int quantity, int returnedQuantity, BigDecimal lineTotal,
                         String currency,
                         FulfilmentStatus status, String carrier, String trackingNumber, Instant shippedAt,
                         Instant deliveredAt, ShippingAddress shippingAddress, Instant placedAt, Instant confirmedAt,
                         Instant updatedAt) {

    public static Fulfilment of(Order order, OrderItem item) {
        return new Fulfilment(item.getId(), order.getId(), order.getOrderNumber(), order.getStatus(),
                order.getUserId(), item.getVendorId(), item.getProductId(), item.getSku(), item.getProductName(),
                item.getImageUrl(), item.getUnitPrice(), item.getQuantity(), item.getReturnedQuantity(),
                item.getLineTotal(),
                order.getCurrency(), item.getFulfilmentStatus(), item.getCarrier(), item.getTrackingNumber(),
                item.getShippedAt(), item.getDeliveredAt(), order.getShippingAddress(), order.getCreatedAt(),
                order.getConfirmedAt(), order.getUpdatedAt());
    }

    public boolean belongsTo(String candidateVendorId) {
        return vendorId != null && vendorId.equals(candidateVendorId);
    }
}
