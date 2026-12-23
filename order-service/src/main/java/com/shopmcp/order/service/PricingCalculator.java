package com.shopmcp.order.service;

import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.util.Money;
import java.math.BigDecimal;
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

    public OrderTotals totals(List<OrderItem> items) {
        BigDecimal subtotal = Money.normalize(items.stream()
                .map(OrderItem::getLineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal shippingFee = shippingFee(subtotal);
        int itemCount = items.stream().mapToInt(OrderItem::getQuantity).sum();
        return new OrderTotals(subtotal, shippingFee, Money.normalize(subtotal.add(shippingFee)), itemCount);
    }
}
