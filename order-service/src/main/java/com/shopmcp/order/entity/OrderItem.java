package com.shopmcp.order.entity;

import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

public class OrderItem {

    private String id;
    private String productId;
    private String vendorId;
    private String sku;
    private String productName;
    private String imageUrl;
    private BigDecimal unitPrice;
    private int quantity;
    private BigDecimal lineTotal;
    private BigDecimal discount = Money.normalize(BigDecimal.ZERO);
    private int returnedQuantity;
    private String openReturnId;
    private FulfilmentStatus fulfilmentStatus;
    private String carrier;
    private String trackingNumber;
    private Instant shippedAt;
    private Instant deliveredAt;
    private Instant createdAt;
    private Instant updatedAt;

    public boolean isPending() {
        return fulfilmentStatus == FulfilmentStatus.PENDING;
    }

    public boolean isCancelled() {
        return fulfilmentStatus == FulfilmentStatus.CANCELLED;
    }

    public boolean isDelivered() {
        return fulfilmentStatus == FulfilmentStatus.DELIVERED;
    }

    public boolean isShippedOrDelivered() {
        return fulfilmentStatus == FulfilmentStatus.SHIPPED || fulfilmentStatus == FulfilmentStatus.DELIVERED
                || fulfilmentStatus == FulfilmentStatus.RETURNED;
    }

    public boolean belongsTo(String candidateVendorId) {
        return vendorId != null && vendorId.equals(candidateVendorId);
    }

    public void ship(String shipCarrier, String shipTrackingNumber, Instant now) {
        fulfilmentStatus = FulfilmentStatus.SHIPPED;
        carrier = shipCarrier;
        trackingNumber = shipTrackingNumber;
        shippedAt = now;
        updatedAt = now;
    }

    public void deliver(Instant now) {
        fulfilmentStatus = FulfilmentStatus.DELIVERED;
        deliveredAt = now;
        updatedAt = now;
    }

    public void cancel(Instant now) {
        fulfilmentStatus = FulfilmentStatus.CANCELLED;
        updatedAt = now;
    }

    public void restorePending(Instant now) {
        fulfilmentStatus = FulfilmentStatus.PENDING;
        updatedAt = now;
    }

    public int returnableQuantity() {
        return isDelivered() ? quantity - returnedQuantity : 0;
    }

    public BigDecimal refundFor(int units) {
        BigDecimal paid = lineTotal.subtract(discount);
        return share(paid, returnedQuantity + units).subtract(share(paid, returnedQuantity));
    }

    public BigDecimal keptAmount() {
        return share(lineTotal, quantity - returnedQuantity);
    }

    public void openReturn(String returnId, Instant now) {
        openReturnId = returnId;
        updatedAt = now;
    }

    public void closeReturn(Instant now) {
        openReturnId = null;
        updatedAt = now;
    }

    public void completeReturn(int units, Instant now) {
        returnedQuantity += units;
        if (returnedQuantity >= quantity) {
            fulfilmentStatus = FulfilmentStatus.RETURNED;
        }
        closeReturn(now);
    }

    private BigDecimal share(BigDecimal amount, int units) {
        return amount.multiply(BigDecimal.valueOf(units))
                .divide(BigDecimal.valueOf(quantity), Money.SCALE, RoundingMode.HALF_UP);
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getProductId() {
        return productId;
    }

    public void setProductId(String productId) {
        this.productId = productId;
    }

    public String getVendorId() {
        return vendorId;
    }

    public void setVendorId(String vendorId) {
        this.vendorId = vendorId;
    }

    public String getSku() {
        return sku;
    }

    public void setSku(String sku) {
        this.sku = sku;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public void setUnitPrice(BigDecimal unitPrice) {
        this.unitPrice = unitPrice;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }

    public void setLineTotal(BigDecimal lineTotal) {
        this.lineTotal = lineTotal;
    }

    public BigDecimal getDiscount() {
        return discount;
    }

    public void setDiscount(BigDecimal discount) {
        this.discount = discount;
    }

    public int getReturnedQuantity() {
        return returnedQuantity;
    }

    public void setReturnedQuantity(int returnedQuantity) {
        this.returnedQuantity = returnedQuantity;
    }

    public String getOpenReturnId() {
        return openReturnId;
    }

    public void setOpenReturnId(String openReturnId) {
        this.openReturnId = openReturnId;
    }

    public FulfilmentStatus getFulfilmentStatus() {
        return fulfilmentStatus;
    }

    public void setFulfilmentStatus(FulfilmentStatus fulfilmentStatus) {
        this.fulfilmentStatus = fulfilmentStatus;
    }

    public String getCarrier() {
        return carrier;
    }

    public void setCarrier(String carrier) {
        this.carrier = carrier;
    }

    public String getTrackingNumber() {
        return trackingNumber;
    }

    public void setTrackingNumber(String trackingNumber) {
        this.trackingNumber = trackingNumber;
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
}
