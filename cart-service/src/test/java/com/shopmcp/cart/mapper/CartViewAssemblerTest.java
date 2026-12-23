package com.shopmcp.cart.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.dto.response.CartItemIssue;
import com.shopmcp.cart.dto.response.CartItemResponse;
import com.shopmcp.cart.dto.response.CartResponse;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CartViewAssemblerTest {

    private static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    private static final String FIRST = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";
    private static final String SECOND = "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53";
    private static final Instant ADDED = Instant.parse("2026-10-14T08:55:12Z");

    private final CartViewAssembler assembler = new CartViewAssembler();

    @Test
    void removedProductHasOnlyTheRemovedIssueAndNoPrice() {
        Cart cart = cart(CartItem.newLine(FIRST, 1, ADDED));

        CartResponse response = assembler.assemble(cart, Map.of(), Optional.of(Map.of(FIRST, stock(FIRST, 5))));

        CartItemResponse line = response.items().getFirst();
        assertThat(line.issues()).containsExactly(CartItemIssue.PRODUCT_REMOVED);
        assertThat(line.name()).isNull();
        assertThat(line.unitPrice()).isNull();
        assertThat(line.lineTotal()).isNull();
        assertThat(line.purchasable()).isNull();
        assertThat(line.availableQuantity()).isNull();
        assertThat(line.currency()).isEqualTo("INR");
        assertThat(response.subtotal()).isEqualByComparingTo("0.00");
        assertThat(response.hasIssues()).isTrue();
    }

    @Test
    void notPurchasableCombinesWithStockIssue() {
        Cart cart = cart(CartItem.newLine(FIRST, 2, ADDED));

        CartResponse response = assembler.assemble(cart, Map.of(FIRST, product(FIRST, "10.50", false)),
                Optional.of(Map.of(FIRST, stock(FIRST, 0))));

        CartItemResponse line = response.items().getFirst();
        assertThat(line.issues()).containsExactly(CartItemIssue.NOT_PURCHASABLE, CartItemIssue.OUT_OF_STOCK);
        assertThat(line.inStock()).isFalse();
        assertThat(line.availableQuantity()).isZero();
        assertThat(line.lineTotal()).isEqualByComparingTo("21.00");
        assertThat(response.subtotal()).isEqualByComparingTo("0.00");
    }

    @Test
    void productUnknownToInventoryIsOutOfStock() {
        Cart cart = cart(CartItem.newLine(FIRST, 1, ADDED));

        CartResponse response = assembler.assemble(cart, Map.of(FIRST, product(FIRST, "99.99", true)),
                Optional.of(Map.of()));

        assertThat(response.items().getFirst().issues()).containsExactly(CartItemIssue.OUT_OF_STOCK);
        assertThat(response.items().getFirst().inStock()).isFalse();
    }

    @Test
    void validLinesAreSummedWithScaleTwo() {
        Cart cart = cart(CartItem.newLine(FIRST, 3, ADDED), CartItem.newLine(SECOND, 1, ADDED.plusSeconds(1)));

        CartResponse response = assembler.assemble(cart,
                Map.of(FIRST, product(FIRST, "1299", true), SECOND, product(SECOND, "0.10", true)),
                Optional.of(Map.of(FIRST, stock(FIRST, 3), SECOND, stock(SECOND, 9))));

        assertThat(response.items()).allSatisfy(line -> assertThat(line.issues()).isEmpty());
        assertThat(response.items().getFirst().unitPrice()).isEqualTo(new BigDecimal("1299.00"));
        assertThat(response.items().getFirst().lineTotal()).isEqualTo(new BigDecimal("3897.00"));
        assertThat(response.subtotal()).isEqualTo(new BigDecimal("3897.10"));
        assertThat(response.itemCount()).isEqualTo(2);
        assertThat(response.totalQuantity()).isEqualTo(4);
        assertThat(response.hasIssues()).isFalse();
        assertThat(response.updatedAt()).isEqualTo(ADDED);
    }

    @Test
    void unknownAvailabilityOmitsStockFields() {
        Cart cart = cart(CartItem.newLine(FIRST, 3, ADDED));

        CartResponse response = assembler.assemble(cart, Map.of(FIRST, product(FIRST, "5.00", true)),
                Optional.empty());

        CartItemResponse line = response.items().getFirst();
        assertThat(line.availableQuantity()).isNull();
        assertThat(line.inStock()).isNull();
        assertThat(line.issues()).isEmpty();
        assertThat(response.subtotal()).isEqualByComparingTo("15.00");
    }

    @Test
    void emptyCartHasZeroSubtotalAndNoTimestamp() {
        CartResponse response = CartViewAssembler.empty();

        assertThat(response.items()).isEmpty();
        assertThat(response.subtotal()).isEqualTo(new BigDecimal("0.00"));
        assertThat(response.updatedAt()).isNull();
        assertThat(response.hasIssues()).isFalse();
    }

    private static Cart cart(CartItem... items) {
        return new Cart(USER_ID, List.of(items), ADDED, ADDED);
    }

    private static ProductSnapshotDto product(String id, String price, boolean purchasable) {
        return new ProductSnapshotDto(id, "vendor-1", "SKU-1", "Product", new BigDecimal(price), "INR",
                purchasable ? "ACTIVE" : "INACTIVE", purchasable, "https://img/" + id);
    }

    private static AvailabilityDto stock(String productId, int available) {
        return new AvailabilityDto(productId, available, available > 0);
    }
}
