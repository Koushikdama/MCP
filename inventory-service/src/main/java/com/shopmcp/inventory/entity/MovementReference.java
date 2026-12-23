package com.shopmcp.inventory.entity;

public record MovementReference(MovementReferenceType type, String id) {

    public static MovementReference manual() {
        return new MovementReference(MovementReferenceType.MANUAL, null);
    }

    public static MovementReference product(String productId) {
        return new MovementReference(MovementReferenceType.PRODUCT, productId);
    }

    public static MovementReference reservation(String reservationId) {
        return new MovementReference(MovementReferenceType.RESERVATION, reservationId);
    }

    public static MovementReference order(String orderId) {
        return new MovementReference(MovementReferenceType.ORDER, orderId);
    }

    public boolean isKeyed() {
        return id != null;
    }
}
