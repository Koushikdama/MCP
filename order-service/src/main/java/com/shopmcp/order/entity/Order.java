package com.shopmcp.order.entity;

import com.shopmcp.order.util.Ids;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class Order {

    private String id;
    private String orderNumber;
    private String userId;
    private OrderStatus status;
    private CancellationReason cancellationReason;
    private BigDecimal subtotal;
    private String couponCode;
    private BigDecimal discount = Money.normalize(BigDecimal.ZERO);
    private BigDecimal shippingFee;
    private BigDecimal totalAmount;
    private String currency;
    private int itemCount;
    private ShippingAddress shippingAddress;
    private String reservationId;
    private String paymentId;
    private PaymentStatusSnapshot paymentStatus;
    private Instant paymentLockUntil;
    private String note;
    private Instant expiresAt;
    private Instant confirmedAt;
    private Instant shippedAt;
    private Instant deliveredAt;
    private Instant cancelledAt;
    private Instant createdAt;
    private Instant updatedAt;
    private List<OrderItem> items = new ArrayList<>();
    private List<StatusHistoryEntry> statusHistory = new ArrayList<>();

    public boolean isPaymentLocked(Instant now) {
        return paymentLockUntil != null && paymentLockUntil.isAfter(now);
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && expiresAt.isBefore(now);
    }

    public boolean hasCapturedPayment() {
        return paymentStatus == PaymentStatusSnapshot.SUCCEEDED;
    }

    public boolean isVisibleToVendors() {
        return confirmedAt != null;
    }

    public boolean hasShippedItems() {
        return items.stream().anyMatch(OrderItem::isShippedOrDelivered);
    }

    public Set<String> vendorIds() {
        Set<String> vendorIds = new LinkedHashSet<>();
        items.forEach(item -> vendorIds.add(item.getVendorId()));
        return vendorIds;
    }

    public List<OrderItem> itemsOf(String vendorId) {
        return items.stream().filter(item -> item.belongsTo(vendorId)).toList();
    }

    public Optional<OrderItem> findItem(String itemId) {
        return items.stream().filter(item -> item.getId().equals(itemId)).findFirst();
    }

    public void recordStatus(OrderStatus to, String reason, Actor actor, Instant now) {
        statusHistory.add(new StatusHistoryEntry(Ids.newId(), status, to, reason, actor.id(), actor.role(), now));
        status = to;
        updatedAt = now;
    }

    public void cancel(CancellationReason reason, String historyReason, Actor actor, Instant now) {
        items.stream().filter(OrderItem::isPending).forEach(item -> item.cancel(now));
        cancellationReason = reason;
        cancelledAt = now;
        paymentLockUntil = null;
        recordStatus(OrderStatus.CANCELLED, historyReason, actor, now);
    }

    public void cancelPendingItems(Instant now) {
        items.stream().filter(OrderItem::isPending).forEach(item -> item.cancel(now));
        updatedAt = now;
    }

    public void restoreCancelledItems(Instant now) {
        items.stream().filter(OrderItem::isCancelled).forEach(item -> item.restorePending(now));
        updatedAt = now;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public void setOrderNumber(String orderNumber) {
        this.orderNumber = orderNumber;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public void setStatus(OrderStatus status) {
        this.status = status;
    }

    public CancellationReason getCancellationReason() {
        return cancellationReason;
    }

    public void setCancellationReason(CancellationReason cancellationReason) {
        this.cancellationReason = cancellationReason;
    }

    public BigDecimal getSubtotal() {
        return subtotal;
    }

    public void setSubtotal(BigDecimal subtotal) {
        this.subtotal = subtotal;
    }

    public String getCouponCode() {
        return couponCode;
    }

    public void setCouponCode(String couponCode) {
        this.couponCode = couponCode;
    }

    public BigDecimal getDiscount() {
        return discount;
    }

    public void setDiscount(BigDecimal discount) {
        this.discount = discount;
    }

    public BigDecimal getShippingFee() {
        return shippingFee;
    }

    public void setShippingFee(BigDecimal shippingFee) {
        this.shippingFee = shippingFee;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public int getItemCount() {
        return itemCount;
    }

    public void setItemCount(int itemCount) {
        this.itemCount = itemCount;
    }

    public ShippingAddress getShippingAddress() {
        return shippingAddress;
    }

    public void setShippingAddress(ShippingAddress shippingAddress) {
        this.shippingAddress = shippingAddress;
    }

    public String getReservationId() {
        return reservationId;
    }

    public void setReservationId(String reservationId) {
        this.reservationId = reservationId;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(String paymentId) {
        this.paymentId = paymentId;
    }

    public PaymentStatusSnapshot getPaymentStatus() {
        return paymentStatus;
    }

    public void setPaymentStatus(PaymentStatusSnapshot paymentStatus) {
        this.paymentStatus = paymentStatus;
    }

    public Instant getPaymentLockUntil() {
        return paymentLockUntil;
    }

    public void setPaymentLockUntil(Instant paymentLockUntil) {
        this.paymentLockUntil = paymentLockUntil;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public void setConfirmedAt(Instant confirmedAt) {
        this.confirmedAt = confirmedAt;
    }

    public Instant getShippedAt() {
        return shippedAt;
    }

    public void setShippedAt(Instant shippedAt) {
        this.shippedAt = shippedAt;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public void setDeliveredAt(Instant deliveredAt) {
        this.deliveredAt = deliveredAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public void setCancelledAt(Instant cancelledAt) {
        this.cancelledAt = cancelledAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public List<OrderItem> getItems() {
        return items;
    }

    public void setItems(List<OrderItem> items) {
        this.items = new ArrayList<>(items);
    }

    public List<StatusHistoryEntry> getStatusHistory() {
        return statusHistory;
    }

    public void setStatusHistory(List<StatusHistoryEntry> statusHistory) {
        this.statusHistory = new ArrayList<>(statusHistory);
    }
}
