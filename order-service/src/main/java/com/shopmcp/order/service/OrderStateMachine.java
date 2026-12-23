package com.shopmcp.order.service;

import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.InvalidOrderStateException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class OrderStateMachine {

    private final Map<OrderStatus, Set<OrderStatus>> transitions = buildTransitions();

    public boolean canTransition(OrderStatus from, OrderStatus to) {
        return transitions.getOrDefault(from, Set.of()).contains(to);
    }

    public void requireTransition(Order order, OrderStatus to) {
        if (!canTransition(order.getStatus(), to)) {
            throw new InvalidOrderStateException(order.getStatus(),
                    "An order in status " + order.getStatus() + " cannot move to " + to + ".");
        }
    }

    public boolean isPayable(OrderStatus status) {
        return status == OrderStatus.PENDING_PAYMENT || status == OrderStatus.PAYMENT_FAILED;
    }

    public boolean isUnpaidCancellable(OrderStatus status) {
        return isPayable(status);
    }

    public boolean canShip(OrderStatus status) {
        return status == OrderStatus.CONFIRMED || status == OrderStatus.PARTIALLY_SHIPPED;
    }

    private static Map<OrderStatus, Set<OrderStatus>> buildTransitions() {
        Map<OrderStatus, Set<OrderStatus>> map = new EnumMap<>(OrderStatus.class);
        map.put(OrderStatus.PENDING_PAYMENT,
                EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.PAYMENT_FAILED, OrderStatus.CANCELLED));
        map.put(OrderStatus.PAYMENT_FAILED,
                EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.PAYMENT_FAILED, OrderStatus.CANCELLED));
        map.put(OrderStatus.CONFIRMED,
                EnumSet.of(OrderStatus.PARTIALLY_SHIPPED, OrderStatus.SHIPPED, OrderStatus.CANCELLED));
        map.put(OrderStatus.PARTIALLY_SHIPPED, EnumSet.of(OrderStatus.SHIPPED));
        map.put(OrderStatus.SHIPPED, EnumSet.of(OrderStatus.DELIVERED));
        return Map.copyOf(map);
    }
}
