package com.shopmcp.cart.service;

import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

final class CartFixtures {

    static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    static final String AIRDOPES = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";
    static final String MIXER = "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53";
    static final String WATCH = "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31";
    static final Instant CREATED = Instant.parse("2026-10-14T08:55:12Z");
    static final Instant NOW = Instant.parse("2026-10-14T09:30:00Z");

    private CartFixtures() {
    }

    static ProductSnapshotDto product(String id, String name, String price, boolean purchasable) {
        return new ProductSnapshotDto(id, "vendor-1", "SKU-" + name, name, new BigDecimal(price), "INR",
                purchasable ? "ACTIVE" : "INACTIVE", purchasable, "https://img/" + id);
    }

    static AvailabilityDto stock(String productId, int available) {
        return new AvailabilityDto(productId, available, available > 0);
    }

    static Cart cartWith(CartItem... items) {
        return new Cart(USER_ID, List.of(items), CREATED, CREATED);
    }

    static CartItem line(String productId, int quantity) {
        return CartItem.newLine(productId, quantity, CREATED);
    }

    static Cart fullCart(int lines) {
        List<CartItem> items = IntStream.range(0, lines)
                .mapToObj(index -> CartItem.newLine(String.format("00000000-0000-4000-8000-%012d", index), 1,
                        CREATED.plusSeconds(index)))
                .toList();
        return new Cart(USER_ID, items, CREATED, CREATED);
    }
}
