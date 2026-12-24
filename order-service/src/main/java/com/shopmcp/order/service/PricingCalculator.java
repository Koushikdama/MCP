package com.shopmcp.order.service;

import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class PricingCalculator {

    private final OrderProperties.Shipping shipping;

    public PricingCalculator(OrderProperties properties) {
        this.shipping = properties.shipping();
    }

    public BigDecimal lineTotal(BigDecimal unitPrice, int quantity) {
        return Money.normalize(unitPrice.multiply(BigDecimal.valueOf(quantity)));
    }

    public BigDecimal shippingFee(BigDecimal subtotal) {
        return Money.normalize(subtotal.compareTo(shipping.freeThreshold()) >= 0 ? BigDecimal.ZERO : shipping.fee());
    }

    public BigDecimal subtotal(List<OrderItem> items) {
        return Money.normalize(items.stream()
                .map(OrderItem::getLineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    public OrderTotals totals(List<OrderItem> items) {
        return totals(items, Money.normalize(BigDecimal.ZERO));
    }

    public OrderTotals totals(List<OrderItem> items, BigDecimal discount) {
        BigDecimal subtotal = subtotal(items);
        BigDecimal shippingFee = shippingFee(subtotal);
        int itemCount = items.stream().mapToInt(OrderItem::getQuantity).sum();
        return new OrderTotals(subtotal, discount, shippingFee,
                Money.normalize(subtotal.subtract(discount).add(shippingFee)), itemCount);
    }

    public void spreadDiscount(List<OrderItem> items, BigDecimal discount) {
        BigDecimal remainingDiscount = discount;
        BigDecimal remainingTotal = subtotal(items);
        for (OrderItem item : items) {
            BigDecimal share = remainingTotal.signum() == 0 ? Money.normalize(BigDecimal.ZERO)
                    : remainingDiscount.multiply(item.getLineTotal())
                            .divide(remainingTotal, Money.SCALE, RoundingMode.HALF_UP);
            item.setDiscount(share);
            remainingDiscount = remainingDiscount.subtract(share);
            remainingTotal = remainingTotal.subtract(item.getLineTotal());
        }
    }
}
