package com.shopmcp.inventory.repository;

public record InventoryFilter(String vendorId, boolean lowStockOnly) {
}
