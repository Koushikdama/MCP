package com.shopmcp.order.service;

import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.dto.NotificationRequestDto;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class OrderNotifier {

    private static final Logger log = LoggerFactory.getLogger(OrderNotifier.class);
    private static final String USER = "USER";
    private static final String VENDOR = "VENDOR";
    private static final String IN_APP = "IN_APP";
    private static final String EMAIL = "EMAIL";
    private static final String REFERENCE_TYPE = "ORDER";
    private static final List<String> IN_APP_ONLY = List.of(IN_APP);
    private static final List<String> IN_APP_AND_EMAIL = List.of(IN_APP, EMAIL);

    private final NotificationClient client;

    public OrderNotifier(NotificationClient client) {
        this.client = client;
    }

    public void orderPlaced(Order order) {
        send(toUser(order, "ORDER_PLACED", "Order placed", "Your order " + order.getOrderNumber()
                + " has been placed. Pay " + order.getTotalAmount() + " " + order.getCurrency() + " before "
                + order.getExpiresAt() + ".", IN_APP_ONLY));
    }

    public void orderConfirmed(Order order) {
        send(toUser(order, "ORDER_CONFIRMED", "Order confirmed", "Your payment for order "
                + order.getOrderNumber() + " was received and the order is confirmed.", IN_APP_AND_EMAIL));
        order.vendorIds().forEach(vendorId -> send(toVendor(order, vendorId, "NEW_ORDER_FOR_VENDOR",
                "New order received", "Order " + order.getOrderNumber() + " contains "
                        + order.itemsOf(vendorId).size() + " item line(s) from your store.")));
    }

    public void paymentFailed(Order order, String failureCode) {
        send(toUser(order, "PAYMENT_FAILED", "Payment failed", "The payment for order " + order.getOrderNumber()
                + " was declined (" + failureCode + "). You can retry before " + order.getExpiresAt() + ".",
                IN_APP_ONLY));
    }

    public void orderCancelled(Order order, boolean notifyVendors) {
        send(toUser(order, "ORDER_CANCELLED", "Order cancelled", "Your order " + order.getOrderNumber()
                + " has been cancelled.", IN_APP_AND_EMAIL));
        if (notifyVendors) {
            order.vendorIds().forEach(vendorId -> send(toVendor(order, vendorId, "ORDER_CANCELLED",
                    "Order cancelled", "Order " + order.getOrderNumber() + " has been cancelled. Do not ship it.")));
        }
    }

    public void orderShipped(Order order, OrderItem item) {
        send(toUser(order, "ORDER_SHIPPED", "Item shipped", item.getProductName() + " from order "
                + order.getOrderNumber() + " was shipped via " + item.getCarrier() + " (tracking "
                + item.getTrackingNumber() + ").", IN_APP_AND_EMAIL));
    }

    public void orderDelivered(Order order) {
        send(toUser(order, "ORDER_DELIVERED", "Order delivered", "Your order " + order.getOrderNumber()
                + " has been delivered.", IN_APP_ONLY));
    }

    private NotificationRequestDto toUser(Order order, String type, String title, String message,
                                          List<String> channels) {
        return new NotificationRequestDto(USER, order.getUserId(), type, title, message, channels, REFERENCE_TYPE,
                order.getId());
    }

    private NotificationRequestDto toVendor(Order order, String vendorId, String type, String title,
                                            String message) {
        return new NotificationRequestDto(VENDOR, vendorId, type, title, message, IN_APP_AND_EMAIL, REFERENCE_TYPE,
                order.getId());
    }

    private void send(NotificationRequestDto request) {
        Mono.defer(() -> client.send(request))
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Notification failed")
                            .addKeyValue("type", request.type())
                            .addKeyValue("orderId", request.referenceId())
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.empty();
                })
                .subscribe();
    }
}
