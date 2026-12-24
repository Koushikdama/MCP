package com.shopmcp.order.mapper;

import com.shopmcp.order.dto.response.OrderItemResponse;
import com.shopmcp.order.dto.response.OrderResponse;
import com.shopmcp.order.dto.response.OrderSummaryResponse;
import com.shopmcp.order.dto.response.PaymentSummaryResponse;
import com.shopmcp.order.dto.response.ShippingAddressResponse;
import com.shopmcp.order.dto.response.StatusHistoryResponse;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.ShippingAddress;
import com.shopmcp.order.entity.StatusHistoryEntry;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class OrderMapper {

    public OrderResponse toResponse(Order order) {
        return response(order, false);
    }

    public OrderResponse toFullResponse(Order order) {
        return response(order, true);
    }

    public OrderSummaryResponse toSummary(Order order) {
        return summary(order, false);
    }

    public OrderSummaryResponse toFullSummary(Order order) {
        return summary(order, true);
    }

    public ShippingAddressResponse toAddressResponse(ShippingAddress address) {
        if (address == null) {
            return null;
        }
        return new ShippingAddressResponse(address.fullName(), address.phone(), address.line1(), address.line2(),
                address.city(), address.state(), address.postalCode(), address.country());
    }

    private OrderResponse response(Order order, boolean full) {
        return new OrderResponse(order.getId(), order.getOrderNumber(), full ? order.getUserId() : null,
                order.getStatus(), order.getCancellationReason(), order.getSubtotal(), order.getCouponCode(),
                order.getDiscount(), order.getShippingFee(),
                order.getTotalAmount(), order.getCurrency(), order.getItemCount(), items(order),
                toAddressResponse(order.getShippingAddress()), payment(order),
                full ? order.getReservationId() : null, order.getNote(), order.getExpiresAt(),
                order.getConfirmedAt(), order.getShippedAt(), order.getDeliveredAt(), order.getCancelledAt(),
                order.getCreatedAt(), order.getUpdatedAt(),
                order.getStatusHistory().stream().map(entry -> history(entry, full)).toList());
    }

    private OrderSummaryResponse summary(Order order, boolean full) {
        Optional<OrderItem> firstItem = order.getItems().stream().findFirst();
        return new OrderSummaryResponse(order.getId(), order.getOrderNumber(), full ? order.getUserId() : null,
                order.getStatus(), full ? order.getCancellationReason() : null, order.getTotalAmount(),
                order.getCurrency(), order.getItemCount(),
                firstItem.map(OrderItem::getProductName).orElse(null),
                firstItem.map(OrderItem::getImageUrl).orElse(null),
                order.getExpiresAt(), order.getCreatedAt(), full ? order.getUpdatedAt() : null);
    }

    private List<OrderItemResponse> items(Order order) {
        return order.getItems().stream().map(this::item).toList();
    }

    private OrderItemResponse item(OrderItem item) {
        return new OrderItemResponse(item.getId(), item.getProductId(), item.getVendorId(), item.getSku(),
                item.getProductName(), item.getImageUrl(), item.getUnitPrice(), item.getQuantity(),
                item.getLineTotal(), item.getDiscount(), item.getReturnedQuantity(), item.getOpenReturnId(),
                item.getFulfilmentStatus(), item.getCarrier(), item.getTrackingNumber(),
                item.getShippedAt(), item.getDeliveredAt());
    }

    private PaymentSummaryResponse payment(Order order) {
        if (order.getPaymentId() == null) {
            return null;
        }
        return new PaymentSummaryResponse(order.getPaymentId(), order.getPaymentStatus());
    }

    private StatusHistoryResponse history(StatusHistoryEntry entry, boolean full) {
        return new StatusHistoryResponse(entry.fromStatus(), entry.toStatus(), entry.reason(),
                full ? entry.changedBy() : null, entry.changedByRole(), entry.createdAt());
    }
}
