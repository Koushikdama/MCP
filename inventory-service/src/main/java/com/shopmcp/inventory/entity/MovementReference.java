package com.shopmcp.inventory.entity;

public record MovementReference(MovementReferenceType type, String id, String key) {

    public static MovementReference manual() {
        return new MovementReference(MovementReferenceType.MANUAL, null, null);
    }

    public static MovementReference product(String productId) {
        return new MovementReference(MovementReferenceType.PRODUCT, productId, productId);
    }

    public static MovementReference reservation(String reservationId) {
        return new MovementReference(MovementReferenceType.RESERVATION, reservationId, reservationId);
    }

    public static MovementReference order(String orderId) {
        return new MovementReference(MovementReferenceType.ORDER, orderId, orderId);
    }

    public static MovementReference orderReturn(String orderId, String key) {
        return new MovementReference(MovementReferenceType.ORDER, orderId, key);
    }

    public boolean isKeyed() {
        return key != null;
    }
}
