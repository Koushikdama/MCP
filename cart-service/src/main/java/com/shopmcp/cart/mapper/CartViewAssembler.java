package com.shopmcp.cart.mapper;

import com.shopmcp.cart.client.dto.AvailabilityDto;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.dto.response.CartItemIssue;
import com.shopmcp.cart.dto.response.CartItemResponse;
import com.shopmcp.cart.dto.response.CartResponse;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import com.shopmcp.cart.util.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class CartViewAssembler {

    private static final BigDecimal ZERO = Money.normalize(BigDecimal.ZERO);

    public CartResponse assemble(Cart cart, Map<String, ProductSnapshotDto> products,
                                 Optional<Map<String, AvailabilityDto>> availability) {
        List<CartItemResponse> lines = cart.items().stream()
                .map(item -> line(item, products.get(item.productId()), availability))
                .toList();
        int totalQuantity = lines.stream().mapToInt(CartItemResponse::quantity).sum();
        BigDecimal subtotal = lines.stream()
                .filter(line -> line.issues().isEmpty())
                .map(CartItemResponse::lineTotal)
                .reduce(ZERO, BigDecimal::add);
        boolean hasIssues = lines.stream().anyMatch(line -> !line.issues().isEmpty());
        return new CartResponse(lines, lines.size(), totalQuantity, Money.normalize(subtotal), Money.CURRENCY,
                hasIssues, cart.updatedAt());
    }

    public static CartResponse empty() {
        return new CartResponse(List.of(), 0, 0, ZERO, Money.CURRENCY, false, null);
    }

    private CartItemResponse line(CartItem item, ProductSnapshotDto product,
                                  Optional<Map<String, AvailabilityDto>> availability) {
        if (product == null) {
            return removed(item);
        }
        List<CartItemIssue> issues = new ArrayList<>();
        if (!product.purchasable()) {
            issues.add(CartItemIssue.NOT_PURCHASABLE);
        }
        Optional<Stock> stock = availability.map(known -> stock(item, known.get(item.productId())));
        stock.flatMap(Stock::issue).ifPresent(issues::add);
        BigDecimal unitPrice = Money.normalize(product.price());
        BigDecimal lineTotal = Money.normalize(unitPrice.multiply(BigDecimal.valueOf(item.quantity())));
        return new CartItemResponse(item.productId(), product.name(), product.sku(), product.primaryImageUrl(),
                unitPrice, currency(product), item.quantity(), lineTotal, product.purchasable(),
                stock.map(Stock::availableQuantity).orElse(null), stock.map(Stock::inStock).orElse(null), issues);
    }

    private static CartItemResponse removed(CartItem item) {
        return new CartItemResponse(item.productId(), null, null, null, null, Money.CURRENCY, item.quantity(),
                null, null, null, null, List.of(CartItemIssue.PRODUCT_REMOVED));
    }

    private static Stock stock(CartItem item, AvailabilityDto availability) {
        int available = availability == null ? 0 : Math.max(availability.availableQuantity(), 0);
        if (available == 0) {
            return new Stock(0, false, Optional.of(CartItemIssue.OUT_OF_STOCK));
        }
        Optional<CartItemIssue> issue = available < item.quantity()
                ? Optional.of(CartItemIssue.QUANTITY_EXCEEDS_STOCK)
                : Optional.empty();
        return new Stock(available, true, issue);
    }

    private static String currency(ProductSnapshotDto product) {
        return product.currency() == null ? Money.CURRENCY : product.currency();
    }

    private record Stock(Integer availableQuantity, Boolean inStock, Optional<CartItemIssue> issue) {
    }
}
