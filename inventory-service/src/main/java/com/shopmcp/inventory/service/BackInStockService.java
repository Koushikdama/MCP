package com.shopmcp.inventory.service;

import com.shopmcp.inventory.client.ProductClient;
import com.shopmcp.inventory.entity.InventoryItem;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class BackInStockService {

    private static final Logger log = LoggerFactory.getLogger(BackInStockService.class);

    private final ProductClient productClient;

    public BackInStockService(ProductClient productClient) {
        this.productClient = productClient;
    }

    public static boolean isBackInStock(InventoryItem before, InventoryItem after) {
        return before.availableQuantity() <= 0 && after.availableQuantity() > 0;
    }

    public Mono<Void> announce(List<String> productIds) {
        if (productIds.isEmpty()) {
            return Mono.empty();
        }
        return Mono.deferContextual(context -> {
            Flux.fromIterable(productIds)
                    .concatMap(this::send)
                    .contextWrite(context)
                    .subscribe();
            return Mono.empty();
        });
    }

    private Mono<Void> send(String productId) {
        return productClient.announceBackInStock(productId)
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Back in stock announcement failed")
                            .addKeyValue("productId", productId)
                            .setCause(error)
                            .log();
                    return Mono.empty();
                });
    }
}
