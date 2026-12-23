package com.shopmcp.inventory.mapper;

import com.shopmcp.inventory.dto.response.AvailabilityDto;
import com.shopmcp.inventory.dto.response.InventoryDto;
import com.shopmcp.inventory.dto.response.InventoryResponse;
import com.shopmcp.inventory.entity.InventoryItem;

public final class InventoryMapper {

    private InventoryMapper() {
    }

    public static InventoryResponse toResponse(InventoryItem item) {
        return new InventoryResponse(item.productId(), item.vendorId(), item.availableQuantity(),
                item.reservedQuantity(), item.lowStockThreshold(), item.isLowStock(), item.updatedAt());
    }

    public static InventoryDto toDto(InventoryItem item) {
        return new InventoryDto(item.productId(), item.vendorId(), item.availableQuantity(), item.reservedQuantity(),
                item.lowStockThreshold());
    }

    public static AvailabilityDto toAvailability(InventoryItem item) {
        return new AvailabilityDto(item.productId(), item.availableQuantity(), item.availableQuantity() > 0);
    }
}
