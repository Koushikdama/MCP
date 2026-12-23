package com.shopmcp.inventory.entity;

import java.time.Instant;

public record InventoryItem(String productId, String vendorId, int availableQuantity, int reservedQuantity,
                            int lowStockThreshold, boolean lowStockNotified, Instant createdAt, Instant updatedAt) {

    public static InventoryItem newItem(String productId, String vendorId, int initialQuantity, int lowStockThreshold,
                                        Instant now) {
        return new InventoryItem(productId, vendorId, initialQuantity, 0, lowStockThreshold, false, now, now);
    }

    public boolean isLowStock() {
        return availableQuantity <= lowStockThreshold;
    }

    public boolean belongsTo(String candidateVendorId) {
        return vendorId.equals(candidateVendorId);
    }

    public InventoryItem withQuantities(int available, int reserved, Instant at) {
        return new InventoryItem(productId, vendorId, available, reserved, lowStockThreshold, lowStockNotified,
                createdAt, at);
    }

    public InventoryItem withLowStockThreshold(int threshold, Instant at) {
        return new InventoryItem(productId, vendorId, availableQuantity, reservedQuantity, threshold,
                lowStockNotified, createdAt, at);
    }

    public InventoryItem withLowStockNotified(boolean notified) {
        return new InventoryItem(productId, vendorId, availableQuantity, reservedQuantity, lowStockThreshold,
                notified, createdAt, updatedAt);
    }
}
