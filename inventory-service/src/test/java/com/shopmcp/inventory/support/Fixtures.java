package com.shopmcp.inventory.support;

import com.shopmcp.inventory.config.InventoryProperties;
import com.shopmcp.inventory.entity.InventoryItem;
import com.shopmcp.inventory.entity.ReservationItem;
import com.shopmcp.inventory.entity.ReservationStatus;
import com.shopmcp.inventory.entity.StockReservation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

public final class Fixtures {

    public static final Instant NOW = Instant.parse("2026-10-14T10:15:30.123Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    public static final String VENDOR_ID = "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34";
    public static final String OTHER_VENDOR_ID = "c3e5a7b9-1d2f-4b6c-8e0a-3f5b7d9e1c42";
    public static final String PRODUCT_A = "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20";
    public static final String PRODUCT_B = "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53";
    public static final String ORDER_ID = "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23";
    public static final String RESERVATION_ID = "2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80";
    public static final String USER_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

    private Fixtures() {
    }

    public static InventoryProperties properties() {
        return new InventoryProperties(1_000_000, 5, new InventoryProperties.Reservation(15),
                new InventoryProperties.Expiry(Duration.ofMinutes(5), 100),
                new InventoryProperties.VendorCache(Duration.ofSeconds(60), 10_000));
    }

    public static InventoryItem item(String productId, int available, int reserved, int threshold,
                                     boolean notified) {
        return new InventoryItem(productId, VENDOR_ID, available, reserved, threshold, notified,
                NOW.minusSeconds(3600), NOW.minusSeconds(3600));
    }

    public static StockReservation reservation(ReservationStatus status, ReservationItem... items) {
        return new StockReservation(RESERVATION_ID, ORDER_ID, status, NOW.plusSeconds(900), null, null,
                List.of(items), Map.of(), NOW.minusSeconds(60), NOW.minusSeconds(60));
    }
}
