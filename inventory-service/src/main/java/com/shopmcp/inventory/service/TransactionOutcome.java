package com.shopmcp.inventory.service;

import com.shopmcp.inventory.entity.InventoryItem;
import java.util.List;

public record TransactionOutcome<T>(T value, List<InventoryItem> lowStockAlerts) {

    public TransactionOutcome {
        lowStockAlerts = List.copyOf(lowStockAlerts);
    }

    public static <T> TransactionOutcome<T> withoutAlerts(T value) {
        return new TransactionOutcome<>(value, List.of());
    }
}
