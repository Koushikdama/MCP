package com.shopmcp.inventory.service;

import com.shopmcp.inventory.entity.InventoryItem;

public record LowStockEvaluation(InventoryItem item, boolean alertDue) {
}
