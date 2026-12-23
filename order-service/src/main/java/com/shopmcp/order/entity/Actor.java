package com.shopmcp.order.entity;

public record Actor(String id, ChangedByRole role) {

    public static final String SYSTEM_ID = "SYSTEM";

    public static Actor system() {
        return new Actor(SYSTEM_ID, ChangedByRole.SYSTEM);
    }

    public static Actor user(String userId) {
        return new Actor(userId, ChangedByRole.USER);
    }

    public static Actor vendor(String userId) {
        return new Actor(userId, ChangedByRole.VENDOR);
    }

    public static Actor admin(String userId) {
        return new Actor(userId, ChangedByRole.ADMIN);
    }
}
