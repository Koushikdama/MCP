package com.shopmcp.inventory.service;

import com.shopmcp.inventory.entity.InventoryItem;
import java.util.Objects;

public record InventoryScope(String userId, String vendorId) {

    public InventoryScope {
        Objects.requireNonNull(userId, "userId");
    }

    public static InventoryScope allStores(String userId) {
        return new InventoryScope(userId, null);
    }

    public static InventoryScope ownStore(String userId, String vendorId) {
        return new InventoryScope(userId, Objects.requireNonNull(vendorId, "vendorId"));
    }

    public boolean coversAllStores() {
        return vendorId == null;
    }

    public boolean covers(InventoryItem item) {
        return coversAllStores() || item.belongsTo(vendorId);
    }

    public String vendorFilter(String requestedVendorId) {
        return coversAllStores() ? requestedVendorId : vendorId;
    }
}
