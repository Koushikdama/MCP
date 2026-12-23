package com.shopmcp.cart.entity;

import java.time.Instant;

public record CartItem(String productId, int quantity, Instant addedAt, Instant updatedAt) {

    public static CartItem newLine(String productId, int quantity, Instant now) {
        return new CartItem(productId, quantity, now, now);
    }

    public CartItem withQuantity(int newQuantity, Instant now) {
        return new CartItem(productId, newQuantity, addedAt, now);
    }
}
