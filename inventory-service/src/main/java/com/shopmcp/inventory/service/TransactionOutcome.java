package com.shopmcp.inventory.service;

import com.shopmcp.inventory.entity.InventoryItem;
import java.util.List;

public record TransactionOutcome<T>(T value, List<InventoryItem> lowStockAlerts, List<String> backInStock) {

    public TransactionOutcome {
        lowStockAlerts = List.copyOf(lowStockAlerts);
        backInStock = List.copyOf(backInStock);
    }

    public static <T> TransactionOutcome<T> withoutAlerts(T value) {
        return new TransactionOutcome<>(value, List.of(), List.of());
    }

    public static <T> TransactionOutcome<T> withLowStock(T value, List<InventoryItem> lowStockAlerts) {
        return new TransactionOutcome<>(value, lowStockAlerts, List.of());
    }

    public static <T> TransactionOutcome<T> withBackInStock(T value, List<String> backInStock) {
        return new TransactionOutcome<>(value, List.of(), backInStock);
    }
}
