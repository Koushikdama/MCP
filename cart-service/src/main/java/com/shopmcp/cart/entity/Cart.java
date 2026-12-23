package com.shopmcp.cart.entity;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public record Cart(String userId, List<CartItem> items, Instant createdAt, Instant updatedAt) {

    private static final Comparator<CartItem> BY_ADDED_AT = Comparator.comparing(CartItem::addedAt)
            .thenComparing(CartItem::productId);

    public Cart {
        items = items.stream().sorted(BY_ADDED_AT).toList();
    }

    public static Cart create(String userId, Instant now) {
        return new Cart(userId, List.of(), now, now);
    }

    public Optional<CartItem> line(String productId) {
        return items.stream().filter(item -> item.productId().equals(productId)).findFirst();
    }

    public boolean contains(String productId) {
        return line(productId).isPresent();
    }

    public int quantityOf(String productId) {
        return line(productId).map(CartItem::quantity).orElse(0);
    }

    public int lineCount() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public List<String> productIds() {
        return items.stream().map(CartItem::productId).toList();
    }

    public Cart withLine(CartItem line, Instant now) {
        List<CartItem> updated = Stream.concat(otherLines(line.productId()), Stream.of(line)).toList();
        return new Cart(userId, updated, createdAt, now);
    }

    public Cart withoutLine(String productId, Instant now) {
        return new Cart(userId, otherLines(productId).toList(), createdAt, now);
    }

    private Stream<CartItem> otherLines(String productId) {
        return items.stream().filter(item -> !item.productId().equals(productId));
    }
}
