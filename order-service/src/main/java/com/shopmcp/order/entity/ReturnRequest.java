package com.shopmcp.order.entity;

import java.math.BigDecimal;
import java.time.Instant;

public record ReturnRequest(String id, String orderId, String orderNumber, String itemId, String userId,
                            String vendorId, String productId, String productName, String paymentId, int quantity,
                            ReturnReason reason, String comment, ReturnStatus status, BigDecimal refundAmount,
                            String currency, boolean restock, String decisionNote, String decidedBy,
                            ChangedByRole decidedByRole, Instant requestedAt, Instant decidedAt, Instant completedAt,
                            Instant updatedAt) {

    public static ReturnRequest requested(String id, Order order, OrderItem item, int quantity, ReturnReason reason,
                                          String comment, Instant now) {
        return new ReturnRequest(id, order.getId(), order.getOrderNumber(), item.getId(), order.getUserId(),
                item.getVendorId(), item.getProductId(), item.getProductName(), order.getPaymentId(), quantity,
                reason, comment, ReturnStatus.REQUESTED, item.refundFor(quantity), order.getCurrency(), true, null,
                null, null, now, null, null, now);
    }

    public ReturnRequest accepted(boolean backToStock, String note, Actor actor, Instant now) {
        return new ReturnRequest(id, orderId, orderNumber, itemId, userId, vendorId, productId, productName,
                paymentId, quantity, reason, comment, ReturnStatus.ACCEPTED, refundAmount, currency, backToStock,
                note, actor.id(), actor.role(), requestedAt, now, null, now);
    }

    public ReturnRequest rejected(String note, Actor actor, Instant now) {
        return closed(ReturnStatus.REJECTED, note, actor, now);
    }

    public ReturnRequest cancelled(Actor actor, Instant now) {
        return closed(ReturnStatus.CANCELLED, null, actor, now);
    }

    public ReturnRequest completed(Instant now) {
        return new ReturnRequest(id, orderId, orderNumber, itemId, userId, vendorId, productId, productName,
                paymentId, quantity, reason, comment, ReturnStatus.COMPLETED, refundAmount, currency, restock,
                decisionNote, decidedBy, decidedByRole, requestedAt, decidedAt, now, now);
    }

    private ReturnRequest closed(ReturnStatus closedStatus, String note, Actor actor, Instant now) {
        return new ReturnRequest(id, orderId, orderNumber, itemId, userId, vendorId, productId, productName,
                paymentId, quantity, reason, comment, closedStatus, refundAmount, currency, restock, note,
                actor.id(), actor.role(), requestedAt, now, null, now);
    }
}
