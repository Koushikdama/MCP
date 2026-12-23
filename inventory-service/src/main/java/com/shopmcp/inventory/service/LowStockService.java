package com.shopmcp.inventory.service;

import com.shopmcp.inventory.client.NotificationClient;
import com.shopmcp.inventory.client.dto.NotificationRequestDto;
import com.shopmcp.inventory.entity.InventoryItem;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class LowStockService {

    static final String RECIPIENT_TYPE = "VENDOR";
    static final String NOTIFICATION_TYPE = "LOW_STOCK";
    static final String TITLE = "Low stock alert";
    static final List<String> CHANNELS = List.of("IN_APP", "EMAIL");
    static final String REFERENCE_TYPE = "PRODUCT";
    private static final Logger log = LoggerFactory.getLogger(LowStockService.class);

    private final NotificationClient notificationClient;

    public LowStockService(NotificationClient notificationClient) {
        this.notificationClient = notificationClient;
    }

    public LowStockEvaluation evaluate(InventoryItem item) {
        if (item.isLowStock() && !item.lowStockNotified()) {
            return new LowStockEvaluation(item.withLowStockNotified(true), true);
        }
        return new LowStockEvaluation(resetIfRecovered(item), false);
    }

    public InventoryItem resetIfRecovered(InventoryItem item) {
        if (!item.isLowStock() && item.lowStockNotified()) {
            return item.withLowStockNotified(false);
        }
        return item;
    }

    public Mono<Void> notifyVendors(List<InventoryItem> lowItems) {
        if (lowItems.isEmpty()) {
            return Mono.empty();
        }
        return Mono.deferContextual(context -> {
            Flux.fromIterable(lowItems)
                    .concatMap(this::send)
                    .contextWrite(context)
                    .subscribe();
            return Mono.empty();
        });
    }

    private Mono<Void> send(InventoryItem item) {
        return notificationClient.send(toNotification(item))
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Low stock notification failed")
                            .addKeyValue("productId", item.productId())
                            .addKeyValue("vendorId", item.vendorId())
                            .setCause(error)
                            .log();
                    return Mono.empty();
                });
    }

    static NotificationRequestDto toNotification(InventoryItem item) {
        String message = "Only " + item.availableQuantity() + " unit(s) left for product " + item.productId()
                + " (threshold " + item.lowStockThreshold() + "). Restock soon.";
        return new NotificationRequestDto(RECIPIENT_TYPE, item.vendorId(), NOTIFICATION_TYPE, TITLE, message,
                CHANNELS, REFERENCE_TYPE, item.productId());
    }
}
