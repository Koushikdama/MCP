package com.shopmcp.notification.security;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum Permission {

    USERS_READ("users:read", "View users and their details"),
    USERS_MANAGE("users:manage", "Enable / disable user accounts"),
    VENDORS_READ("vendors:read", "View vendor applications and profiles"),
    VENDORS_MANAGE("vendors:manage", "Approve, reject, suspend, reactivate vendors"),
    CATEGORIES_MANAGE("categories:manage", "Create, update, delete categories"),
    PRODUCTS_READ("products:read", "View all products, any status"),
    PRODUCTS_MODERATE("products:moderate", "Activate / deactivate any product"),
    INVENTORY_READ("inventory:read", "View all inventory and stock movements"),
    ORDERS_READ("orders:read", "View all orders"),
    ORDERS_MANAGE("orders:manage", "Mark delivered, cancel any order"),
    PAYMENTS_READ("payments:read", "View all payments"),
    REVIEWS_MODERATE("reviews:moderate", "Hide or show any product review"),
    COUPONS_MANAGE("coupons:manage", "Create and manage coupons"),
    SUPPORT_MANAGE("support:manage", "Read, answer and close customer queries"),
    PAYOUTS_READ("payouts:read", "View vendor balances and payouts"),
    PAYOUTS_MANAGE("payouts:manage", "Record vendor payouts");

    private static final Map<String, Permission> BY_VALUE = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(Permission::value, Function.identity()));
    private static final Set<String> ALL_VALUES = BY_VALUE.keySet();

    private final String value;
    private final String description;

    Permission(String value, String description) {
        this.value = value;
        this.description = description;
    }

    public String value() {
        return value;
    }

    public String description() {
        return description;
    }

    public static Optional<Permission> fromValue(String value) {
        return Optional.ofNullable(BY_VALUE.get(value));
    }

    public static boolean isPermission(String value) {
        return BY_VALUE.containsKey(value);
    }

    public static Set<String> allValues() {
        return ALL_VALUES;
    }
}
