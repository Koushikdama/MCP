package com.shopmcp.order.service;

import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.VendorEarning;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class EarningCalculator {

    private final OrderProperties properties;

    public EarningCalculator(OrderProperties properties) {
        this.properties = properties;
    }

    public List<VendorEarning> earningsOf(Order order) {
        Instant deliveredAt = order.getDeliveredAt();
        return order.getItems().stream()
                .filter(OrderItem::isDelivered)
                .map(item -> VendorEarning.of(order, item, properties.payouts().commissionPercent(),
                        deliveredAt.plus(properties.returns().window()), deliveredAt))
                .toList();
    }
}
