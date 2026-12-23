package com.shopmcp.product.service;

import com.shopmcp.product.client.InventoryClient;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.AvailabilityDto;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class CatalogEnrichmentService {

    private static final Logger log = LoggerFactory.getLogger(CatalogEnrichmentService.class);

    private final VendorClient vendorClient;
    private final InventoryClient inventoryClient;

    public CatalogEnrichmentService(VendorClient vendorClient, InventoryClient inventoryClient) {
        this.vendorClient = vendorClient;
        this.inventoryClient = inventoryClient;
    }

    public Mono<Map<String, VendorSummaryDto>> vendorsById(Collection<String> vendorIds) {
        return vendorClient.findByIds(vendorIds)
                .collectMap(VendorSummaryDto::id)
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Store names degraded")
                            .addKeyValue("error", error.getClass().getSimpleName())
                            .log();
                    return Mono.just(Map.of());
                });
    }

    public Mono<Optional<Map<String, AvailabilityDto>>> availabilityById(Collection<String> productIds) {
        return inventoryClient.findAvailability(productIds)
                .collectMap(AvailabilityDto::productId)
                .map(Optional::of)
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Availability degraded")
                            .addKeyValue("error", error.getClass().getSimpleName())
                            .log();
                    return Mono.just(Optional.empty());
                });
    }
}
