package com.shopmcp.order.support;

import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.entity.Actor;
import com.shopmcp.order.entity.FulfilmentStatus;
import com.shopmcp.order.entity.Order;
import com.shopmcp.order.entity.OrderItem;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.entity.PaymentStatusSnapshot;
import com.shopmcp.order.entity.ShippingAddress;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.util.Ids;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class TestData {

    public static final Instant NOW = Instant.parse("2026-10-14T10:15:30.123Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    public static final String USER_ID = "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22";
    public static final String OTHER_USER_ID = "9a9b9c9d-1111-4222-8333-444455556666";
    public static final String ADMIN_ID = "d4e5f6a7-8b9c-4d0e-9f1a-2b3c4d5e6f70";
    public static final String VENDOR_A = "5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6";
    public static final String VENDOR_A_USER = "c2d3e4f5-6a7b-4c8d-9e0f-a1b2c3d4e5f6";
    public static final String VENDOR_B = "8e9f0a1b-2c3d-4e5f-a6b7-c8d9e0f1a2b3";
    public static final String VENDOR_B_USER = "e1e2e3e4-5555-4666-8777-888899990000";
    public static final String ADDRESS_ID = "6b7c8d9e-0f1a-4b2c-9d3e-4f5a6b7c8d9e";
    public static final String PRODUCT_A = "9b2f4c1a-6e3d-4f8a-b1c2-3d4e5f6a7b81";
    public static final String PRODUCT_B = "2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e62";
    public static final String RESERVATION_ID = "0f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a";
    public static final String PAYMENT_ID = "4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d";
    public static final String IDEMPOTENCY_KEY = "1c8e5a2f-3b4d-4e6f-9a0b-7c8d9e0f1a2b";

    private TestData() {
    }

    public static OrderProperties orderProperties() {
        return new OrderProperties(Duration.ofMinutes(15), Duration.ofSeconds(30), 15,
                new OrderProperties.Shipping(new BigDecimal("499.00"), new BigDecimal("49.00")),
                new OrderProperties.ExpiryJob(Duration.ofSeconds(60), Duration.ofSeconds(30), 100, 4),
                new OrderProperties.Idempotency(Duration.ofHours(24), Duration.ofMinutes(2), "0 0 * * * *", 1000),
                new OrderProperties.Returns(Duration.ofDays(7), Duration.ofMinutes(2), 50),
                new OrderProperties.Payouts(new BigDecimal("10.00"), 200));
    }

    public static ClientProperties clientProperties() {
        return new ClientProperties(Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(60), 100);
    }

    public static ServiceUrls serviceUrls(String baseUrl) {
        return new ServiceUrls(baseUrl, baseUrl, baseUrl, baseUrl, baseUrl, baseUrl, baseUrl);
    }

    public static CurrentUser user(String userId) {
        return new CurrentUser(userId, "asha@example.com", "Asha Rao", Set.of("USER"), Set.of());
    }

    public static CurrentUser vendorUser(String userId) {
        return new CurrentUser(userId, "vendor@example.com", "Vendor", Set.of("USER", "VENDOR"), Set.of());
    }

    public static CurrentUser staff(String... permissions) {
        return new CurrentUser(ADMIN_ID, "admin@example.com", "Admin", Set.of("ADMIN"), Set.of(permissions));
    }

    public static Order deliveredOrder(String userId, Instant deliveredAt) {
        Order order = shippedOrder(userId);
        order.getItems().forEach(item -> item.deliver(deliveredAt));
        order.setDeliveredAt(deliveredAt);
        order.setStatus(OrderStatus.DELIVERED);
        return order;
    }

    public static Order shippedOrder(String userId) {
        Order order = confirmedOrder(userId);
        order.getItems().forEach(item -> item.ship("BlueDart", "BD123456", NOW));
        order.setStatus(OrderStatus.SHIPPED);
        return order;
    }

    public static Order pendingOrder(String userId) {
        Order order = new Order();
        order.setId(Ids.newId());
        order.setOrderNumber("ORD-20261014-" + Ids.newId().substring(0, 6).toUpperCase());
        order.setUserId(userId);
        order.setStatus(OrderStatus.PENDING_PAYMENT);
        order.setCurrency("INR");
        List<OrderItem> items = new ArrayList<>();
        items.add(item(PRODUCT_A, VENDOR_A, "ACME-EB-141", "boAt Airdopes 141", "1299.00", 1));
        items.add(item(PRODUCT_B, VENDOR_B, "KK-MLT-FL1000", "Milton Thermosteel Flask 1000 ml", "674.00", 2));
        order.setItems(items);
        order.setSubtotal(new BigDecimal("2647.00"));
        order.setShippingFee(new BigDecimal("0.00"));
        order.setTotalAmount(new BigDecimal("2647.00"));
        order.setItemCount(3);
        order.setShippingAddress(new ShippingAddress("Asha Rao", "+919876543210", "12 MG Road", "Apt 4B",
                "Bengaluru", "Karnataka", "560001", "IN"));
        order.setReservationId(RESERVATION_ID);
        order.setExpiresAt(NOW.plus(Duration.ofMinutes(15)));
        order.setCreatedAt(NOW);
        order.setUpdatedAt(NOW);
        order.recordStatus(OrderStatus.PENDING_PAYMENT, "Checkout", Actor.user(userId), NOW);
        return order;
    }

    public static Order confirmedOrder(String userId) {
        Order order = pendingOrder(userId);
        order.setPaymentId(PAYMENT_ID);
        order.setPaymentStatus(PaymentStatusSnapshot.SUCCEEDED);
        order.setConfirmedAt(NOW);
        order.recordStatus(OrderStatus.CONFIRMED, "Payment SUCCEEDED", Actor.user(userId), NOW);
        return order;
    }

    public static OrderItem item(String productId, String vendorId, String sku, String name, String price,
                                 int quantity) {
        OrderItem item = new OrderItem();
        item.setId(Ids.newId());
        item.setProductId(productId);
        item.setVendorId(vendorId);
        item.setSku(sku);
        item.setProductName(name);
        item.setImageUrl("https://images.example/" + sku + ".jpg");
        item.setUnitPrice(new BigDecimal(price));
        item.setQuantity(quantity);
        item.setLineTotal(new BigDecimal(price).multiply(BigDecimal.valueOf(quantity)));
        item.setFulfilmentStatus(FulfilmentStatus.PENDING);
        item.setCreatedAt(NOW);
        item.setUpdatedAt(NOW);
        return item;
    }
}
